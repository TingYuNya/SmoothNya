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

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Samsung One UI display adapter ({@link VerificationStatus#THEORETICAL}).
 *
 * <p>Implements only verified upstream mechanisms from {@code RESEARCH.md} ({@code Adaptive-Hz} and
 * {@code onehz}):
 * <ul>
 *   <li>{@code Settings.Secure.refresh_rate_mode} strict enum mapping:
 *       {@code 0} = Standard 60 Hz, {@code 1} = Adaptive, {@code 2} = High (NEVER writes literal Hz).</li>
 *   <li>Ordered {@code system/min_refresh_rate=0 -> peak_refresh_rate -> min_refresh_rate} limits.</li>
 *   <li>Read-only {@code SemFloatingFeature} HFR rate discovery ({@code HFR} / {@code SUB_HFR}).</li>
 *   <li>Session-scoped {@code IDisplayManager} {@code IRefreshRateToken} lease hook via Shizuku.</li>
 * </ul>
 */
public final class SamsungOneUiAdapter implements VendorAdapter {

    public static final String KEY_REFRESH_RATE_MODE = "refresh_rate_mode";
    public static final String MODE_STANDARD_60 = "0";
    public static final String MODE_ADAPTIVE = "1";
    public static final String MODE_HIGH = "2";

    public static final String SEM_FEATURE_HFR_RATES =
            "SEC_FLOATING_FEATURE_LCD_CONFIG_HFR_SUPPORTED_REFRESH_RATE";
    public static final String SEM_FEATURE_SUB_HFR_RATES =
            "SEC_FLOATING_FEATURE_LCD_CONFIG_SUB_HFR_SUPPORTED_REFRESH_RATE";

    /**
     * Optional session-scoped {@code IDisplayManager.acquireRefreshRateMin/MaxLimitToken}
     * controller plugged in by a Shizuku UserService (never uses blind hardcoded transaction IDs).
     */
    public interface RefreshRateTokenController {
        boolean isAvailable();

        boolean acquireFixedRateTokens(int targetHz, String tag);

        boolean releaseTokens();
    }

    private final RefreshRateTokenController tokenController;

    public SamsungOneUiAdapter() {
        this(null);
    }

    public SamsungOneUiAdapter(RefreshRateTokenController tokenController) {
        this.tokenController = tokenController;
    }

    @Override
    public VendorId getVendorId() {
        return VendorId.SAMSUNG_ONE_UI;
    }

    @Override
    public String getDisplayName() {
        return VendorId.SAMSUNG_ONE_UI.getDisplayName();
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
        String fp = identity.getFingerprint().toLowerCase(Locale.US);
        boolean isSamsung = mfr.contains("samsung") || brand.contains("samsung");
        boolean hasOneUiProp = identity.hasRomProperty(DeviceIdentity.PROP_ONEUI_VERSION);

        if (!isSamsung && !hasOneUiProp) {
            return 0;
        }
        int score = 0;
        if (isSamsung) score += 50;
        if (hasOneUiProp) score += 35;
        if (identity.hasService("display")) score += 10;
        if (fp.contains("samsung")) score += 5;
        return Math.min(100, score);
    }

    /**
     * Read-only reflection helper querying Samsung's {@code SemFloatingFeature} HFR supported rate
     * list (e.g., {@code "24,30,48,60,80,120"}). Returns an empty list on non-Samsung devices or
     * when hidden API access is restricted.
     */
    public static List<Integer> querySemFloatingFeatureRates(boolean coverDisplay) {
        try {
            Class<?> cls = Class.forName("com.samsung.android.feature.SemFloatingFeature");
            Method getInstance = cls.getMethod("getInstance");
            Object instance = getInstance.invoke(null);
            if (instance == null) {
                return Collections.emptyList();
            }
            Method getString = cls.getMethod("getString", String.class);
            String key = coverDisplay ? SEM_FEATURE_SUB_HFR_RATES : SEM_FEATURE_HFR_RATES;
            Object raw = getString.invoke(instance, key);
            if (!(raw instanceof String str) || str.trim().isEmpty()) {
                return Collections.emptyList();
            }
            List<Integer> rates = new ArrayList<>();
            for (String token : str.split("[,\\s]+")) {
                if (!token.isEmpty()) {
                    try {
                        int hz = Integer.parseInt(token.trim());
                        if (hz > 0 && hz <= 360) {
                            rates.add(hz);
                        }
                    } catch (NumberFormatException ignored) {
                        // Skip non-numeric tokens.
                    }
                }
            }
            Collections.sort(rates);
            return Collections.unmodifiableList(rates);
        } catch (Throwable ignored) {
            return Collections.emptyList();
        }
    }

    /**
     * Maps a {@link RefreshRequest} to Samsung's verified {@code Settings.Secure.refresh_rate_mode}
     * enum value ({@code "0"} = 60 Hz Standard, {@code "1"} = Adaptive, {@code "2"} = High).
     */
    public static String mapRefreshRateModeEnum(RefreshRequest request) {
        if (request.getModeType() == RefreshModeType.AUTO_SYSTEM
                || request.getModeType() == RefreshModeType.DYNAMIC) {
            return MODE_ADAPTIVE;
        }
        return request.getTargetHz() <= 61f ? MODE_STANDARD_60 : MODE_HIGH;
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

        // 1. Optional IDisplayManager IRefreshRateToken lease via Shizuku (session-scoped, Binder-death safe)
        if (tokenController != null
                && tokenController.isAvailable()
                && identity.hasService("display")
                && request.getModeType() == RefreshModeType.FIXED) {
            strategies.add(buildSamsungTokenLeaseStrategy(request, backendManager));
        }

        // 2. Verified Settings.Secure refresh_rate_mode (0/1/2) + ordered min/peak_refresh_rate
        strategies.add(buildSamsungSecureModeStrategy(request, backendManager));

        // 3. Per-app Android Game Mode FPS override on API 33+
        if (request.isPerApp() && identity.getSdkInt() >= 33) {
            strategies.add(VendorStrategyHelper.buildAndroidGameModeFpsStrategy(
                    "samsung_cmd_game_fps", identity, request, backendManager));
        }

        // 4. Generic AOSP ordered min/peak fallback
        strategies.add(VendorStrategyHelper.buildAospOrderedMinPeakStrategy(
                "samsung_aosp_min_peak_ordered",
                request,
                backendManager,
                VerificationStatus.THEORETICAL,
                40));

        return Collections.unmodifiableList(strategies);
    }

    private ExecutionStrategy buildSamsungTokenLeaseStrategy(
            RefreshRequest request,
            BackendManager backendManager) {
        String reqBackendWire = VendorStrategyHelper.resolveRequiredBackendWireKey(
                backendManager,
                BackendId.SHIZUKU,
                BackendCapability.BINDER_SHELL_PROXY,
                BackendCapability.WRITE_SECURE_SETTINGS);
        BackendId boundBackend = BackendId.fromWireKey(reqBackendWire);

        return new ExecutionStrategy() {
            @Override
            public String id() {
                return "samsung_idisplaymanager_token_lease";
            }

            @Override
            public String featureKey() {
                return VendorStrategyHelper.FEATURE_REFRESH;
            }

            @Override
            public String displayName() {
                return "Samsung One UI IDisplayManager IRefreshRateToken Lease";
            }

            @Override
            public String requiredBackendId() {
                return reqBackendWire;
            }

            @Override
            public String requiredServiceName() {
                return "display";
            }

            @Override
            public String requiredDescriptor() {
                return "android.hardware.display.IDisplayManager";
            }

            @Override
            public int minApi() {
                return 31;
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
                return 14;
            }

            @Override
            public boolean supportsRollback() {
                return true;
            }

            @Override
            public StrategyRiskLevel riskLevel() {
                return StrategyRiskLevel.MEDIUM;
            }

            @Override
            public List<SnapshotTarget> snapshotTargets(ExecutionContext context) {
                return Collections.singletonList(
                        new SnapshotTarget(context.getScope(), "secure", KEY_REFRESH_RATE_MODE, MODE_HIGH));
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                long start = System.nanoTime();
                Context androidCtx = VendorStrategyHelper.extractAndroidContext(context);
                ExecResult modePrep = VendorStrategyHelper.writeSettingViaBackend(
                        backendManager, boundBackend, androidCtx, SettingNamespace.SECURE, KEY_REFRESH_RATE_MODE, MODE_HIGH);
                if (!modePrep.isOk()) {
                    return StrategyApplyResult.failed(
                            id(),
                            "Failed to prepare Samsung refresh_rate_mode=2 lease: " + modePrep.getError(),
                            VendorStrategyHelper.elapsedMs(start));
                }
                boolean acquired = tokenController.acquireFixedRateTokens(
                        Math.round(request.getTargetHz()), "SmoothNya");
                long elapsed = VendorStrategyHelper.elapsedMs(start);
                if (!acquired) {
                    return StrategyApplyResult.failed(
                            id(), "IDisplayManager token acquisition declined", elapsed);
                }
                return StrategyApplyResult.ok(
                        id(),
                        "samsung_token:" + Math.round(request.getTargetHz()) + "Hz",
                        elapsed);
            }

            @Override
            public boolean rollback(ExecutionContext context) {
                return tokenController.releaseTokens();
            }
        };
    }

    private ExecutionStrategy buildSamsungSecureModeStrategy(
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
                return "samsung_secure_refresh_rate_mode";
            }

            @Override
            public String featureKey() {
                return VendorStrategyHelper.FEATURE_REFRESH;
            }

            @Override
            public String displayName() {
                return "Samsung One UI refresh_rate_mode (0/1/2) + min/peak_refresh_rate";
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
                return 20;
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
                String modeEnum = mapRefreshRateModeEnum(request);
                List<SnapshotTarget> targets = new ArrayList<>();
                targets.add(new SnapshotTarget(scope, "secure", KEY_REFRESH_RATE_MODE, modeEnum));
                if (request.getModeType() == RefreshModeType.AUTO_SYSTEM) {
                    targets.add(new SnapshotTarget(scope, "system", "min_refresh_rate", null));
                    targets.add(new SnapshotTarget(scope, "system", "peak_refresh_rate", null));
                } else {
                    String formattedTarget = VendorStrategyHelper.formatHzFloat(request.getTargetHz());
                    String expectedMin = request.getModeType() == RefreshModeType.FIXED ? formattedTarget : "0.0";
                    targets.add(new SnapshotTarget(scope, "system", "min_refresh_rate", expectedMin));
                    targets.add(new SnapshotTarget(scope, "system", "peak_refresh_rate", formattedTarget));
                }
                return targets;
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                long start = System.nanoTime();
                Context androidCtx = VendorStrategyHelper.extractAndroidContext(context);
                String modeEnum = mapRefreshRateModeEnum(request);

                ExecResult modeRes = VendorStrategyHelper.writeSettingViaBackend(
                        backendManager, boundBackend, androidCtx, SettingNamespace.SECURE, KEY_REFRESH_RATE_MODE, modeEnum);
                if (!modeRes.isOk()) {
                    return StrategyApplyResult.failed(
                            id(),
                            "Failed writing secure/refresh_rate_mode=" + modeEnum + ": " + modeRes.getError(),
                            VendorStrategyHelper.elapsedMs(start));
                }

                if (request.getModeType() == RefreshModeType.AUTO_SYSTEM) {
                    VendorStrategyHelper.deleteSettingViaBackend(
                            backendManager, boundBackend, androidCtx, SettingNamespace.SYSTEM, "min_refresh_rate");
                    VendorStrategyHelper.deleteSettingViaBackend(
                            backendManager, boundBackend, androidCtx, SettingNamespace.SYSTEM, "peak_refresh_rate");
                    return StrategyApplyResult.ok(id(), "samsung_mode:adaptive", VendorStrategyHelper.elapsedMs(start));
                }

                String formattedTarget = VendorStrategyHelper.formatHzFloat(request.getTargetHz());
                // Ordered write: min=0.0 -> peak -> min (if FIXED)
                if (VendorStrategyHelper.selectGrantedBackend(
                        backendManager, BackendCapability.WRITE_SYSTEM_SETTINGS).isPresent()) {
                    VendorStrategyHelper.writeSettingViaBackend(
                            backendManager, boundBackend, androidCtx, SettingNamespace.SYSTEM, "min_refresh_rate", "0.0");
                    VendorStrategyHelper.writeSettingViaBackend(
                            backendManager, boundBackend, androidCtx, SettingNamespace.SYSTEM, "peak_refresh_rate", formattedTarget);
                    if (request.getModeType() == RefreshModeType.FIXED) {
                        VendorStrategyHelper.writeSettingViaBackend(
                                backendManager, boundBackend, androidCtx, SettingNamespace.SYSTEM, "min_refresh_rate", formattedTarget);
                    }
                }

                return StrategyApplyResult.ok(
                        id(),
                        "samsung_mode=" + modeEnum + ",target=" + formattedTarget + "Hz",
                        VendorStrategyHelper.elapsedMs(start));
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
        return VendorStrategyHelper.buildStandardResolutionStrategies(
                VendorId.SAMSUNG_ONE_UI, identity, request, backendManager);
    }

    @Override
    public List<String> getKnownCaveats() {
        return Collections.unmodifiableList(Arrays.asList(
                "THEORETICAL: derived from upstream open-source research (Adaptive-Hz / onehz), pending direct SmoothNya device verification.",
                "Settings.Secure refresh_rate_mode accepts ONLY enum values 0 (60Hz Standard), 1 (Adaptive), 2 (High) — never write literal Hz.",
                "Samsung hides supported display modes while refresh_rate_mode=0 (Standard); full LTPO rate discovery uses SemFloatingFeature.",
                "IME / Samsung Keyboard window focus transitions should be debounced to prevent rapid refresh-rate flickering."));
    }
}
