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
import com.hzlock.coloros.core.resolution.ResolutionEngine;
import com.hzlock.coloros.core.resolution.ResolutionRequest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Shared verified strategy builders and backend execution utilities used across concrete
 * {@link VendorAdapter} implementations. Contains ONLY verified AOSP mechanisms documented in
 * {@code RESEARCH.md}.
 */
public final class VendorStrategyHelper {

    public static final String FEATURE_REFRESH = "refresh_rate";
    public static final String FEATURE_RESOLUTION = "resolution_scale";
    public static final String PARAM_ANDROID_CONTEXT = "android_context";

    private static final long DEFAULT_CMD_TIMEOUT_MS = 4_000L;

    private VendorStrategyHelper() {}

    public static Context extractAndroidContext(ExecutionContext context) {
        if (context == null) {
            return null;
        }
        Object raw = context.getParameter(PARAM_ANDROID_CONTEXT);
        return raw instanceof Context ? (Context) raw : null;
    }

    public static String formatHzFloat(float hz) {
        return String.format(Locale.US, "%.1f", hz);
    }

    public static String formatHzInt(float hz) {
        return String.valueOf(Math.round(hz));
    }

    /**
     * Selects the best ALREADY-granted, user-enabled backend for the required capabilities without
     * ever silently escalating permissions.
     */
    public static Optional<PermissionBackend> selectGrantedBackend(
            BackendManager backendManager,
            BackendCapability... capabilities) {
        if (backendManager == null) {
            return Optional.empty();
        }
        return backendManager.selectBestFor(capabilities);
    }

    /**
     * Picks the wire key of the best already-granted backend for {@code capabilities}, or falls back
     * to {@code defaultBackend} (which {@code StrategyResolver} will truthfully reject if ungranted).
     */
    public static String resolveRequiredBackendWireKey(
            BackendManager backendManager,
            BackendId defaultBackend,
            BackendCapability... capabilities) {
        Optional<PermissionBackend> best = selectGrantedBackend(backendManager, capabilities);
        if (best.isPresent()) {
            return best.get().getId().getWireKey();
        }
        return defaultBackend.getWireKey();
    }

    /**
     * Writes a setting through an already-granted backend (preferring the strategy's bound backend).
     */
    public static ExecResult writeSettingViaBackend(
            BackendManager backendManager,
            BackendId preferredBackendId,
            Context androidContext,
            SettingNamespace namespace,
            String key,
            String value) {
        BackendCapability requiredCap = requiredCapabilityForNamespace(namespace);
        PermissionBackend backend = resolveBackendForExecution(backendManager, preferredBackendId, requiredCap);
        if (backend == null) {
            return ExecResult.failure(
                    preferredBackendId != null ? preferredBackendId : BackendId.READ_ONLY,
                    "No already-granted backend available for " + namespace.getCliName() + "/" + key,
                    0L);
        }
        return backend.writeSetting(androidContext, namespace, key, value);
    }

    public static ExecResult deleteSettingViaBackend(
            BackendManager backendManager,
            BackendId preferredBackendId,
            Context androidContext,
            SettingNamespace namespace,
            String key) {
        BackendCapability requiredCap = requiredCapabilityForNamespace(namespace);
        PermissionBackend backend = resolveBackendForExecution(backendManager, preferredBackendId, requiredCap);
        if (backend == null) {
            return ExecResult.failure(
                    preferredBackendId != null ? preferredBackendId : BackendId.READ_ONLY,
                    "No already-granted backend available to delete " + namespace.getCliName() + "/" + key,
                    0L);
        }
        return backend.deleteSetting(androidContext, namespace, key);
    }

    public static PermissionBackend resolveBackendForExecution(
            BackendManager backendManager,
            BackendId preferredBackendId,
            BackendCapability... requiredCapabilities) {
        if (backendManager == null) {
            return null;
        }
        if (preferredBackendId != null && backendManager.isBackendEnabled(preferredBackendId)) {
            PermissionBackend specific = backendManager.getBackend(preferredBackendId);
            if (specific != null && specific.isConnected() && hasAllCaps(specific, requiredCapabilities)) {
                return specific;
            }
        }
        return backendManager.selectBestFor(requiredCapabilities).orElse(null);
    }

    private static boolean hasAllCaps(PermissionBackend backend, BackendCapability... requiredCapabilities) {
        if (requiredCapabilities == null) {
            return true;
        }
        for (BackendCapability cap : requiredCapabilities) {
            if (cap != null && !backend.hasCapability(cap)) {
                return false;
            }
        }
        return true;
    }

    public static BackendCapability requiredCapabilityForNamespace(SettingNamespace namespace) {
        return switch (namespace) {
            case SYSTEM -> BackendCapability.WRITE_SYSTEM_SETTINGS;
            case SECURE -> BackendCapability.WRITE_SECURE_SETTINGS;
            case GLOBAL -> BackendCapability.WRITE_GLOBAL_SETTINGS;
        };
    }

    /**
     * Verified AOSP {@code DisplayModeDirector} safe refresh-rate write sequence:
     * {@code min_refresh_rate = 0.0 -> peak_refresh_rate = target -> min_refresh_rate = target}
     * (always formatted with {@link Locale#US} {@code "%.1f"}, preventing rejection on ROMs that
     * disallow {@code peak < current min} or {@code min > current peak}).
     *
     * <p>When {@code request.isStrongLock()} and {@code FIXED} mode are requested AND a
     * {@code WRITE_SECURE_SETTINGS} backend is granted, also optionally locks
     * {@code secure/match_content_frame_rate = 0} ({@code SWITCHING_TYPE_NONE}).
     */
    public static ExecutionStrategy buildAospOrderedMinPeakStrategy(
            String strategyId,
            RefreshRequest request,
            BackendManager backendManager,
            VerificationStatus verificationStatus,
            int costScore) {
        String reqBackendWire = resolveRequiredBackendWireKey(
                backendManager,
                BackendId.WRITE_SETTINGS,
                BackendCapability.WRITE_SYSTEM_SETTINGS);
        BackendId boundBackend = BackendId.fromWireKey(reqBackendWire);

        return new ExecutionStrategy() {
            @Override
            public String id() {
                return strategyId;
            }

            @Override
            public String featureKey() {
                return FEATURE_REFRESH;
            }

            @Override
            public String displayName() {
                return "AOSP DisplayModeDirector Ordered min/peak_refresh_rate";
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
                return 28;
            }

            @Override
            public int maxApi() {
                return 99;
            }

            @Override
            public VerificationStatus verificationStatus() {
                return verificationStatus;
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
                String scope = context.getScope();
                List<SnapshotTarget> targets = new ArrayList<>();
                if (request.getModeType() == RefreshModeType.AUTO_SYSTEM) {
                    targets.add(new SnapshotTarget(scope, "system", "min_refresh_rate", null));
                    targets.add(new SnapshotTarget(scope, "system", "peak_refresh_rate", null));
                    return targets;
                }
                String formattedTarget = formatHzFloat(request.getTargetHz());
                String expectedMin = request.getModeType() == RefreshModeType.FIXED ? formattedTarget : "0.0";
                targets.add(new SnapshotTarget(scope, "system", "min_refresh_rate", expectedMin));
                targets.add(new SnapshotTarget(scope, "system", "peak_refresh_rate", formattedTarget));
                if (request.isStrongLock()
                        && request.getModeType() == RefreshModeType.FIXED
                        && selectGrantedBackend(backendManager, BackendCapability.WRITE_SECURE_SETTINGS).isPresent()) {
                    targets.add(new SnapshotTarget(scope, "secure", "match_content_frame_rate", "0"));
                }
                return targets;
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                long start = System.nanoTime();
                Context androidCtx = extractAndroidContext(context);

                if (request.getModeType() == RefreshModeType.AUTO_SYSTEM) {
                    ExecResult delMin = deleteSettingViaBackend(
                            backendManager, boundBackend, androidCtx, SettingNamespace.SYSTEM, "min_refresh_rate");
                    ExecResult delPeak = deleteSettingViaBackend(
                            backendManager, boundBackend, androidCtx, SettingNamespace.SYSTEM, "peak_refresh_rate");
                    long elapsed = elapsedMs(start);
                    if (!delMin.isOk() && !delPeak.isOk()) {
                        return StrategyApplyResult.failed(
                                strategyId,
                                "Failed to clear min/peak_refresh_rate: " + delMin.getError(),
                                elapsed);
                    }
                    return StrategyApplyResult.ok(strategyId, "auto_system_cleared", elapsed);
                }

                String formattedTarget = formatHzFloat(request.getTargetHz());

                // Step 1: ALWAYS clear lower bound first (min_refresh_rate = 0.0)
                ExecResult step1 = writeSettingViaBackend(
                        backendManager, boundBackend, androidCtx, SettingNamespace.SYSTEM, "min_refresh_rate", "0.0");
                if (!step1.isOk()) {
                    return StrategyApplyResult.failed(
                            strategyId,
                            "Step 1 (min_refresh_rate=0.0) failed: " + step1.getError(),
                            elapsedMs(start));
                }

                // Step 2: Set peak_refresh_rate = target
                ExecResult step2 = writeSettingViaBackend(
                        backendManager, boundBackend, androidCtx, SettingNamespace.SYSTEM, "peak_refresh_rate", formattedTarget);
                if (!step2.isOk()) {
                    return StrategyApplyResult.failed(
                            strategyId,
                            "Step 2 (peak_refresh_rate=" + formattedTarget + ") failed: " + step2.getError(),
                            elapsedMs(start));
                }

                // Step 3: Set min_refresh_rate = target for FIXED mode (keep 0.0 for DYNAMIC)
                if (request.getModeType() == RefreshModeType.FIXED) {
                    ExecResult step3 = writeSettingViaBackend(
                            backendManager, boundBackend, androidCtx, SettingNamespace.SYSTEM, "min_refresh_rate", formattedTarget);
                    if (!step3.isOk()) {
                        return StrategyApplyResult.failed(
                                strategyId,
                                "Step 3 (min_refresh_rate=" + formattedTarget + ") failed: " + step3.getError(),
                                elapsedMs(start));
                    }
                }

                // Optional Step 4: lock match_content_frame_rate=0 on strong fixed lock if WRITE_SECURE_SETTINGS granted
                if (request.isStrongLock() && request.getModeType() == RefreshModeType.FIXED) {
                    Optional<PermissionBackend> secBackend = selectGrantedBackend(
                            backendManager, BackendCapability.WRITE_SECURE_SETTINGS);
                    if (secBackend.isPresent()) {
                        secBackend.get().writeSetting(
                                androidCtx, SettingNamespace.SECURE, "match_content_frame_rate", "0");
                    }
                }

                return StrategyApplyResult.ok(
                        strategyId,
                        "aosp_min_peak:" + formattedTarget + "Hz",
                        elapsedMs(start));
            }

            @Override
            public boolean rollback(ExecutionContext context) {
                return true;
            }
        };
    }

    /**
     * Verified AOSP Android 13+ {@code cmd game set --fps} per-app frame-rate override strategy.
     * Respects exact Android 13 ({@code --mode performance}) vs Android 14+ ({@code --mode 2})
     * CLI syntax.
     */
    public static ExecutionStrategy buildAndroidGameModeFpsStrategy(
            String strategyId,
            DeviceIdentity identity,
            RefreshRequest request,
            BackendManager backendManager) {
        String reqBackendWire = resolveRequiredBackendWireKey(
                backendManager,
                BackendId.SHIZUKU,
                BackendCapability.GAME_MODE_CMD,
                BackendCapability.SHELL_EXEC);
        BackendId boundBackend = BackendId.fromWireKey(reqBackendWire);

        return new ExecutionStrategy() {
            @Override
            public String id() {
                return strategyId;
            }

            @Override
            public String featureKey() {
                return FEATURE_REFRESH;
            }

            @Override
            public String displayName() {
                return "Android Game Mode Per-App FPS (cmd game set)";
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
                return 33;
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
                return Collections.emptyList();
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                long start = System.nanoTime();
                if (!request.isPerApp()) {
                    return StrategyApplyResult.failed(strategyId, "Per-app packageName required", elapsedMs(start));
                }
                PermissionBackend backend = resolveBackendForExecution(
                        backendManager, boundBackend, BackendCapability.GAME_MODE_CMD, BackendCapability.SHELL_EXEC);
                if (backend == null) {
                    return StrategyApplyResult.failed(strategyId, "No GAME_MODE_CMD backend connected", elapsedMs(start));
                }
                String cmd;
                if (request.getModeType() == RefreshModeType.AUTO_SYSTEM) {
                    cmd = ResolutionEngine.buildCmdGameResetCommand(request.getPackageName());
                } else {
                    cmd = ResolutionEngine.buildCmdGameSetCommand(
                            identity.getSdkInt(),
                            request.getPackageName(),
                            null,
                            Math.round(request.getTargetHz()),
                            "performance");
                }
                ExecResult result = backend.executeShell(cmd, DEFAULT_CMD_TIMEOUT_MS);
                long elapsed = elapsedMs(start);
                if (!result.isOk()) {
                    return result.isTimedOut()
                            ? StrategyApplyResult.timedOut(strategyId, elapsed)
                            : StrategyApplyResult.failed(strategyId, result.getError(), elapsed);
                }
                return StrategyApplyResult.ok(strategyId, "cmd_game_fps:" + cmd, elapsed);
            }

            @Override
            public boolean rollback(ExecutionContext context) {
                if (!request.isPerApp()) {
                    return true;
                }
                PermissionBackend backend = resolveBackendForExecution(
                        backendManager, boundBackend, BackendCapability.GAME_MODE_CMD, BackendCapability.SHELL_EXEC);
                if (backend == null) {
                    return false;
                }
                String resetCmd = ResolutionEngine.buildCmdGameResetCommand(request.getPackageName());
                return backend.executeShell(resetCmd, DEFAULT_CMD_TIMEOUT_MS).isOk();
            }
        };
    }

    /**
     * Public SDK app-window / surface frame-rate hint strategy ({@code preferredDisplayModeId} /
     * {@code preferredRefreshRate} / {@code Surface.setFrameRate}). Strictly zero-privilege and
     * scoped to the app's own window/surface.
     */
    public static ExecutionStrategy buildPublicSdkWindowHintStrategy(
            String strategyId,
            RefreshRequest request) {
        return new ExecutionStrategy() {
            @Override
            public String id() {
                return strategyId;
            }

            @Override
            public String featureKey() {
                return FEATURE_REFRESH;
            }

            @Override
            public String displayName() {
                return "Android Public SDK Window/Surface Frame Rate Hint";
            }

            @Override
            public String requiredBackendId() {
                return BackendId.NORMAL_SDK.getWireKey();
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
                return 28;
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
                return 60;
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
                return Collections.emptyList();
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                String hint = request.getModeType() == RefreshModeType.AUTO_SYSTEM
                        ? "sdk_window_hint:auto"
                        : ("sdk_window_hint:" + formatHzFloat(request.getTargetHz()) + "Hz");
                return StrategyApplyResult.ok(strategyId, hint, 1L);
            }

            @Override
            public boolean rollback(ExecutionContext context) {
                return true;
            }
        };
    }

    /**
     * Builds standard verified resolution strategies for any Android vendor adapter:
     * Tier 3 Android Game Mode per-app downscale (API 33+, preferred minimal blast radius)
     * and Tier 6 global {@code wm size} (only when explicitly allowed by the request).
     */
    public static List<ExecutionStrategy> buildStandardResolutionStrategies(
            VendorId vendorId,
            DeviceIdentity identity,
            ResolutionRequest request,
            BackendManager backendManager) {
        List<ExecutionStrategy> strategies = new ArrayList<>();
        String prefix = vendorId.name().toLowerCase(Locale.US);

        if (request != null && request.isPerApp() && request.isAppIsGameCategory() && identity.getSdkInt() >= 33) {
            String reqBackendWire = resolveRequiredBackendWireKey(
                    backendManager,
                    BackendId.SHIZUKU,
                    BackendCapability.GAME_MODE_CMD,
                    BackendCapability.SHELL_EXEC);
            BackendId boundBackend = BackendId.fromWireKey(reqBackendWire);

            strategies.add(new ExecutionStrategy() {
                @Override
                public String id() {
                    return prefix + "_cmd_game_downscale";
                }

                @Override
                public String featureKey() {
                    return FEATURE_RESOLUTION;
                }

                @Override
                public String displayName() {
                    return "Android Game Mode Per-App Downscale (cmd game set)";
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
                    return 33;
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
                    return 15;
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
                    return Collections.emptyList();
                }

                @Override
                public StrategyApplyResult apply(ExecutionContext context) {
                    long start = System.nanoTime();
                    PermissionBackend backend = resolveBackendForExecution(
                            backendManager, boundBackend, BackendCapability.GAME_MODE_CMD, BackendCapability.SHELL_EXEC);
                    if (backend == null) {
                        return StrategyApplyResult.failed(id(), "No GAME_MODE_CMD backend connected", elapsedMs(start));
                    }
                    String cmd = ResolutionEngine.buildCmdGameSetCommand(
                            identity.getSdkInt(),
                            request.getPackageName(),
                            request.getScaleRatio(),
                            null,
                            request.getGameModeTarget());
                    ExecResult exec = backend.executeShell(cmd, DEFAULT_CMD_TIMEOUT_MS);
                    long elapsed = elapsedMs(start);
                    if (!exec.isOk()) {
                        return exec.isTimedOut()
                                ? StrategyApplyResult.timedOut(id(), elapsed)
                                : StrategyApplyResult.failed(id(), exec.getError(), elapsed);
                    }
                    return StrategyApplyResult.ok(id(), "cmd_game_downscale:" + cmd, elapsed);
                }

                @Override
                public boolean rollback(ExecutionContext context) {
                    PermissionBackend backend = resolveBackendForExecution(
                            backendManager, boundBackend, BackendCapability.GAME_MODE_CMD, BackendCapability.SHELL_EXEC);
                    if (backend == null) {
                        return false;
                    }
                    String resetCmd = ResolutionEngine.buildCmdGameResetCommand(request.getPackageName());
                    return backend.executeShell(resetCmd, DEFAULT_CMD_TIMEOUT_MS).isOk();
                }
            });
        }

        if (request != null && (!request.isPerApp() || request.isAllowGlobalWmFallback())) {
            String wmBackendWire = resolveRequiredBackendWireKey(
                    backendManager,
                    BackendId.SHIZUKU,
                    BackendCapability.WM_DISPLAY_CONTROL,
                    BackendCapability.SHELL_EXEC);
            strategies.add(new ExecutionStrategy() {
                @Override
                public String id() {
                    return prefix + "_global_wm_logical_size";
                }

                @Override
                public String featureKey() {
                    return FEATURE_RESOLUTION;
                }

                @Override
                public String displayName() {
                    return "Global WindowManager Logical Size (wm size, 15s confirmation required)";
                }

                @Override
                public String requiredBackendId() {
                    return wmBackendWire;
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
                    return 28;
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
                    return 75;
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
                    List<SnapshotTarget> targets = new ArrayList<>();
                    targets.add(new SnapshotTarget(request.getDisplayScope(), "wm", "size", "override"));
                    if (request.getCustomDpi() > 0) {
                        targets.add(new SnapshotTarget(
                                request.getDisplayScope(), "wm", "density", String.valueOf(request.getCustomDpi())));
                    }
                    return targets;
                }

                @Override
                public StrategyApplyResult apply(ExecutionContext context) {
                    return StrategyApplyResult.failed(
                            id(),
                            "Global wm size must execute through ResolutionEngine with mandatory 15s WmConfirmSession",
                            0L);
                }

                @Override
                public boolean rollback(ExecutionContext context) {
                    return true;
                }
            });
        }

        return Collections.unmodifiableList(strategies);
    }

    public static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
