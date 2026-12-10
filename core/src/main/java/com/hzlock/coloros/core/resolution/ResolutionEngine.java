package com.hzlock.coloros.core.resolution;

import com.hzlock.coloros.core.permission.BackendCapability;
import com.hzlock.coloros.core.permission.BackendId;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.permission.ExecResult;
import com.hzlock.coloros.core.permission.PermissionBackend;
import com.hzlock.coloros.core.recovery.RecoveryManager;
import com.hzlock.coloros.core.recovery.RecoveryReport;
import com.hzlock.coloros.core.recovery.RecoveryTrigger;
import com.hzlock.coloros.core.recovery.SnapshotManager;
import com.hzlock.coloros.core.recovery.StateAccess;

import java.io.IOException;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * 7-tier minimal-blast-radius resolution scaling engine.
 *
 * <p>Core architectural invariants verified against AOSP {@code GameManagerShellCommand} and
 * {@code WindowManagerShellCommand} ({@code RESEARCH.md}):
 * <ol>
 *   <li><b>Minimal blast radius first</b>: evaluates tiers strictly from Tier 1
 *       ({@link ResolutionTier#APP_PUBLIC_CONFIG}) through Tier 3
 *       ({@link ResolutionTier#ANDROID_GAME_MODE_DOWNSCALE}) before ever considering Tier 6
 *       ({@link ResolutionTier#GLOBAL_WM_LOGICAL_SIZE}).</li>
 *   <li><b>Exact Android 13 vs Android 14+ {@code cmd game set} grammar split</b>:
 *       API 33 emits {@code cmd game set --mode performance --downscale <f> <pkg>} (word mode);
 *       API 34+ emits {@code cmd game set --mode 2 --downscale <f> <pkg>} (integer mode) with
 *       discrete validated scale clamping ({@code 0.5..0.9} step {@code 0.05} or {@code disable}).</li>
 *   <li><b>Truthful logical-vs-render disclosure</b>: every {@code wm size} plan sets
 *       {@link ResolutionPlan#isLogicalOnly()} to {@code true} and warns explicitly that logical
 *       display scaling does not guarantee a real in-app GPU render-target change.</li>
 *   <li><b>Mandatory bounds &amp; 15-second rollback</b>: enforces AOSP {@code wm density >= 72},
 *       even-pixel aspect-ratio preservation, per-display isolation (inner/outer/external screens),
 *       rotation-safe canonical dimensions, pre-mutation {@link SnapshotManager} capture, and a
 *       mandatory 15-second {@link WmConfirmSession} countdown with automatic {@link RecoveryManager}
 *       rollback if unconfirmed.</li>
 * </ol>
 */
public final class ResolutionEngine {

    public static final int MIN_SAFE_DENSITY = 72;
    public static final int MIN_SAFE_DIMENSION_PX = 240;
    public static final float GAME_DOWNSCALE_MIN = 0.50f;
    public static final float GAME_DOWNSCALE_MAX = 0.90f;
    public static final float GAME_DOWNSCALE_DISABLE_THRESHOLD = 0.975f;
    private static final long DEFAULT_CMD_TIMEOUT_MS = 4_000L;

    private static final Pattern PACKAGE_NAME_PATTERN =
            Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$");

    /**
     * Canonical orientation-safe physical display baseline registered independently per display ID
     * (primary inner panel, foldable cover screen, or external display).
     */
    public static final class DisplayBaseline {
        private final int displayId;
        private final int canonicalWidth;
        private final int canonicalHeight;
        private final int nativeDpi;
        private final boolean currentlyLandscape;

        public DisplayBaseline(int displayId, int width, int height, int nativeDpi) {
            this(displayId, width, height, nativeDpi, false, true);
        }

        /**
         * Creates a rotation-safe display baseline. When {@code naturalPortrait == true} and
         * {@code width > height} (e.g., sampled while the phone is rotated landscape), canonicalizes
         * storage to natural portrait {@code (min, max)} and marks {@code currentlyLandscape = true}
         * so {@code wm size} never swaps axes across rotations.
         */
        public DisplayBaseline(
                int displayId,
                int width,
                int height,
                int nativeDpi,
                boolean currentlyLandscape,
                boolean naturalPortrait) {
            if (displayId < 0) {
                throw new IllegalArgumentException("displayId must be >= 0");
            }
            if (width < MIN_SAFE_DIMENSION_PX || height < MIN_SAFE_DIMENSION_PX) {
                throw new IllegalArgumentException("Invalid display dimensions: " + width + "x" + height);
            }
            if (nativeDpi < MIN_SAFE_DENSITY) {
                throw new IllegalArgumentException("Invalid nativeDpi (< 72): " + nativeDpi);
            }
            this.displayId = displayId;
            if (naturalPortrait && width > height) {
                this.canonicalWidth = height;
                this.canonicalHeight = width;
                this.currentlyLandscape = true;
            } else {
                this.canonicalWidth = width;
                this.canonicalHeight = height;
                this.currentlyLandscape = currentlyLandscape;
            }
            this.nativeDpi = nativeDpi;
        }

        public int getDisplayId() {
            return displayId;
        }

        public int getCanonicalWidth() {
            return canonicalWidth;
        }

        public int getCanonicalHeight() {
            return canonicalHeight;
        }

        public int getNativeDpi() {
            return nativeDpi;
        }

        public boolean isCurrentlyLandscape() {
            return currentlyLandscape;
        }
    }

    /**
     * Computed even-pixel scaled width/height pair.
     */
    public static final class ScaledDimensions {
        private final int width;
        private final int height;
        private final float effectiveScale;

        public ScaledDimensions(int width, int height, float effectiveScale) {
            this.width = width;
            this.height = height;
            this.effectiveScale = effectiveScale;
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }

        public float getEffectiveScale() {
            return effectiveScale;
        }
    }

    /**
     * Optional plugin handler for lower-blast-radius tiers ({@link ResolutionTier#APP_PUBLIC_CONFIG},
     * {@link ResolutionTier#VENDOR_APP_SCALE}, {@link ResolutionTier#VERIFIED_COMPAT_SCALE},
     * {@link ResolutionTier#VENDOR_PRIVATE_SCALE}).
     */
    public interface TierHandler {
        boolean supports(ResolutionRequest request, int sdkInt);

        ExecResult apply(ResolutionRequest request, ResolutionPlan plan);

        ExecResult reset(ResolutionRequest request);
    }

    /**
     * Structured outcome returned by {@link ResolutionEngine#apply(ResolutionRequest, int)}.
     */
    public static final class ResolutionApplyResult {
        private final boolean succeeded;
        private final ResolutionPlan plan;
        private final WmConfirmSession confirmSession;
        private final String executedCommand;
        private final String detail;

        public ResolutionApplyResult(
                boolean succeeded,
                ResolutionPlan plan,
                WmConfirmSession confirmSession,
                String executedCommand,
                String detail) {
            this.succeeded = succeeded;
            this.plan = plan;
            this.confirmSession = confirmSession;
            this.executedCommand = executedCommand != null ? executedCommand : "";
            this.detail = detail != null ? detail : "";
        }

        public boolean isSucceeded() {
            return succeeded;
        }

        public ResolutionPlan getPlan() {
            return plan;
        }

        public WmConfirmSession getConfirmSession() {
            return confirmSession;
        }

        public String getExecutedCommand() {
            return executedCommand;
        }

        public String getDetail() {
            return detail;
        }
    }

    private final BackendManager backendManager;
    private final SnapshotManager snapshotManager;
    private final RecoveryManager recoveryManager;
    private final StateAccess.Clock clock;
    private final ScheduledExecutorService countdownExecutor;
    private final AtomicLong sessionCounter = new AtomicLong(0);

    private final Map<Integer, DisplayBaseline> displayBaselines = new LinkedHashMap<>();
    private final Map<ResolutionTier, TierHandler> tierHandlers = new EnumMap<>(ResolutionTier.class);
    private final Map<Integer, WmConfirmSession> activeWmSessions = new LinkedHashMap<>();
    private final Map<String, ResolutionTier> activeAppOverrides = new LinkedHashMap<>();

    public ResolutionEngine(
            BackendManager backendManager,
            SnapshotManager snapshotManager,
            RecoveryManager recoveryManager,
            StateAccess.Clock clock) {
        this(backendManager, snapshotManager, recoveryManager, clock, null);
    }

    public ResolutionEngine(
            BackendManager backendManager,
            SnapshotManager snapshotManager,
            RecoveryManager recoveryManager,
            StateAccess.Clock clock,
            ScheduledExecutorService countdownExecutor) {
        this.backendManager = Objects.requireNonNull(backendManager, "backendManager");
        this.snapshotManager = Objects.requireNonNull(snapshotManager, "snapshotManager");
        this.recoveryManager = Objects.requireNonNull(recoveryManager, "recoveryManager");
        this.clock = clock != null ? clock : System::currentTimeMillis;
        this.countdownExecutor = countdownExecutor;
    }

    public synchronized void registerDisplayBaseline(DisplayBaseline baseline) {
        Objects.requireNonNull(baseline, "baseline");
        displayBaselines.put(baseline.getDisplayId(), baseline);
    }

    public synchronized DisplayBaseline getDisplayBaseline(int displayId) {
        return displayBaselines.get(displayId);
    }

    public synchronized void registerTierHandler(ResolutionTier tier, TierHandler handler) {
        Objects.requireNonNull(tier, "tier");
        if (tier == ResolutionTier.ANDROID_GAME_MODE_DOWNSCALE
                || tier == ResolutionTier.GLOBAL_WM_LOGICAL_SIZE
                || tier == ResolutionTier.NATIVE_PASSTHROUGH) {
            throw new IllegalArgumentException("Built-in tier cannot be overridden by custom handler: " + tier);
        }
        if (handler == null) {
            tierHandlers.remove(tier);
        } else {
            tierHandlers.put(tier, handler);
        }
    }

    public synchronized WmConfirmSession getActiveWmSession(int displayId) {
        return activeWmSessions.get(displayId);
    }

    // -------------------------------------------------------------------------
    // 7-Tier Minimal-Blast-Radius Planning
    // -------------------------------------------------------------------------

    /**
     * Selects the minimal-blast-radius {@link ResolutionTier} and computes orientation-safe,
     * aspect-ratio-preserving target dimensions and density for {@code request}.
     */
    public synchronized ResolutionPlan plan(ResolutionRequest request, int sdkInt) {
        Objects.requireNonNull(request, "request");

        DisplayBaseline baseline = displayBaselines.get(request.getDisplayId());
        if (baseline == null) {
            baseline = new DisplayBaseline(request.getDisplayId(), 1080, 2400, 420);
        }

        ScaledDimensions dims = computeScaledDimensions(
                baseline.getCanonicalWidth(),
                baseline.getCanonicalHeight(),
                request.getScaleRatio(),
                request.getCustomWidth(),
                request.getCustomHeight(),
                request.isPreserveAspectRatio());

        int targetDpi = resolveAndValidateTargetDpi(baseline.getNativeDpi(), request.getCustomDpi(), dims.getEffectiveScale());

        // Check if request is effectively 1:1 passthrough with no custom overrides
        boolean isPassthrough = !request.hasExplicitDimensions()
                && request.getCustomDpi() <= 0
                && Math.abs(request.getScaleRatio() - 1.0f) < 0.005f;
        if (isPassthrough) {
            return new ResolutionPlan(
                    request.getDisplayId(),
                    ResolutionTier.NATIVE_PASSTHROUGH,
                    baseline.getCanonicalWidth(),
                    baseline.getCanonicalHeight(),
                    baseline.getNativeDpi(),
                    baseline.getCanonicalWidth(),
                    baseline.getCanonicalHeight(),
                    baseline.getNativeDpi(),
                    1.0f,
                    false,
                    false,
                    baseline.isCurrentlyLandscape(),
                    "",
                    "Native panel passthrough (1.0x scale).");
        }

        // Strict 7-tier minimal-blast-radius cascade for per-app requests
        if (request.isPerApp()) {
            // Tier 1: APP_PUBLIC_CONFIG
            if (isCustomTierSupported(ResolutionTier.APP_PUBLIC_CONFIG, request, sdkInt)) {
                return buildPerAppPlan(ResolutionTier.APP_PUBLIC_CONFIG, baseline, dims, targetDpi, "", "");
            }
            // Tier 2: VENDOR_APP_SCALE
            if (isCustomTierSupported(ResolutionTier.VENDOR_APP_SCALE, request, sdkInt)) {
                return buildPerAppPlan(ResolutionTier.VENDOR_APP_SCALE, baseline, dims, targetDpi, "", "");
            }
            // Tier 3: ANDROID_GAME_MODE_DOWNSCALE (API 33+, CATEGORY_GAME, downscale <= 1.0, GAME_MODE_CMD granted)
            if (canUseAndroidGameModeDownscale(request, sdkInt)) {
                String cmd = buildCmdGameSetCommand(
                        sdkInt,
                        request.getPackageName(),
                        request.getScaleRatio(),
                        null,
                        request.getGameModeTarget());
                return buildPerAppPlan(
                        ResolutionTier.ANDROID_GAME_MODE_DOWNSCALE,
                        baseline,
                        dims,
                        targetDpi,
                        cmd,
                        "Per-app Game Mode downscale takes effect on next app launch; read-back is not exposed by AOSP.");
            }
            // Tier 4: VERIFIED_COMPAT_SCALE
            if (isCustomTierSupported(ResolutionTier.VERIFIED_COMPAT_SCALE, request, sdkInt)) {
                return buildPerAppPlan(ResolutionTier.VERIFIED_COMPAT_SCALE, baseline, dims, targetDpi, "", "");
            }
            // Tier 5: VENDOR_PRIVATE_SCALE
            if (isCustomTierSupported(ResolutionTier.VENDOR_PRIVATE_SCALE, request, sdkInt)) {
                return buildPerAppPlan(ResolutionTier.VENDOR_PRIVATE_SCALE, baseline, dims, targetDpi, "", "");
            }
            // Tier 6: GLOBAL_WM_LOGICAL_SIZE (ONLY if caller explicitly opted into allowGlobalWmFallback)
            if (request.isAllowGlobalWmFallback() && hasWmDisplayControlBackend()) {
                return buildGlobalWmPlan(request.getDisplayId(), baseline, dims, targetDpi, request.getCustomDpi() > 0);
            }
            // Tier 7: Honest fallback to NATIVE_PASSTHROUGH when no safe tier is eligible
            return new ResolutionPlan(
                    request.getDisplayId(),
                    ResolutionTier.NATIVE_PASSTHROUGH,
                    baseline.getCanonicalWidth(),
                    baseline.getCanonicalHeight(),
                    baseline.getNativeDpi(),
                    baseline.getCanonicalWidth(),
                    baseline.getCanonicalHeight(),
                    baseline.getNativeDpi(),
                    1.0f,
                    false,
                    false,
                    baseline.isCurrentlyLandscape(),
                    "",
                    "No eligible per-app scaling tier available and global wm fallback is disabled.");
        }

        // Global display scaling request -> Tier 6 (GLOBAL_WM_LOGICAL_SIZE) if backend granted
        if (hasWmDisplayControlBackend()) {
            return buildGlobalWmPlan(request.getDisplayId(), baseline, dims, targetDpi, request.getCustomDpi() > 0);
        }

        return new ResolutionPlan(
                request.getDisplayId(),
                ResolutionTier.NATIVE_PASSTHROUGH,
                baseline.getCanonicalWidth(),
                baseline.getCanonicalHeight(),
                baseline.getNativeDpi(),
                baseline.getCanonicalWidth(),
                baseline.getCanonicalHeight(),
                baseline.getNativeDpi(),
                1.0f,
                false,
                false,
                baseline.isCurrentlyLandscape(),
                "",
                "No already-granted WM_DISPLAY_CONTROL backend available for global wm size.");
    }

    private boolean isCustomTierSupported(ResolutionTier tier, ResolutionRequest request, int sdkInt) {
        TierHandler handler = tierHandlers.get(tier);
        return handler != null && handler.supports(request, sdkInt);
    }

    private boolean canUseAndroidGameModeDownscale(ResolutionRequest request, int sdkInt) {
        if (!request.isPerApp() || !request.isAppIsGameCategory() || sdkInt < 33) {
            return false;
        }
        if (request.getScaleRatio() > ResolutionRequest.MAX_DOWNSCALE_RATIO) {
            return false;
        }
        return backendManager.selectBestFor(BackendCapability.GAME_MODE_CMD, BackendCapability.SHELL_EXEC).isPresent();
    }

    private boolean hasWmDisplayControlBackend() {
        return backendManager.selectBestFor(BackendCapability.WM_DISPLAY_CONTROL, BackendCapability.SHELL_EXEC).isPresent();
    }

    private static ResolutionPlan buildPerAppPlan(
            ResolutionTier tier,
            DisplayBaseline baseline,
            ScaledDimensions dims,
            int targetDpi,
            String command,
            String warning) {
        return new ResolutionPlan(
                baseline.getDisplayId(),
                tier,
                baseline.getCanonicalWidth(),
                baseline.getCanonicalHeight(),
                baseline.getNativeDpi(),
                dims.getWidth(),
                dims.getHeight(),
                targetDpi,
                dims.getEffectiveScale(),
                false,
                false,
                baseline.isCurrentlyLandscape(),
                command,
                warning);
    }

    private static ResolutionPlan buildGlobalWmPlan(
            int displayId,
            DisplayBaseline baseline,
            ScaledDimensions dims,
            int targetDpi,
            boolean includeDensity) {
        String sizeCmd = buildWmSizeCommand(displayId, dims.getWidth(), dims.getHeight());
        String fullCmd = includeDensity
                ? (sizeCmd + " && " + buildWmDensityCommand(displayId, targetDpi))
                : sizeCmd;
        return new ResolutionPlan(
                displayId,
                ResolutionTier.GLOBAL_WM_LOGICAL_SIZE,
                baseline.getCanonicalWidth(),
                baseline.getCanonicalHeight(),
                baseline.getNativeDpi(),
                dims.getWidth(),
                dims.getHeight(),
                targetDpi,
                dims.getEffectiveScale(),
                true, // wm size is ALWAYS logical-only != real app GPU render resolution!
                true, // MANDATORY 15-second confirmation countdown + automatic rollback!
                baseline.isCurrentlyLandscape(),
                fullCmd,
                "Logical display size only (wm size != guaranteed real app GPU render resolution). "
                        + "Requires confirmation within 15 seconds or will auto-rollback.");
    }

    // -------------------------------------------------------------------------
    // Execution & Rollback
    // -------------------------------------------------------------------------

    /**
     * Plans and executes {@code request} through the selected minimal-blast-radius tier.
     * For {@link ResolutionTier#GLOBAL_WM_LOGICAL_SIZE}, captures pre-mutation snapshots in
     * {@link SnapshotManager} BEFORE executing {@code wm size}/{@code wm density} and starts a
     * mandatory 15-second {@link WmConfirmSession}.
     */
    public synchronized ResolutionApplyResult apply(ResolutionRequest request, int sdkInt) {
        Objects.requireNonNull(request, "request");
        ResolutionPlan plan;
        try {
            plan = plan(request, sdkInt);
        } catch (IllegalArgumentException validationErr) {
            return new ResolutionApplyResult(false, null, null, "", validationErr.getMessage());
        }

        ResolutionTier tier = plan.getSelectedTier();
        switch (tier) {
            case NATIVE_PASSTHROUGH -> {
                boolean wasNoOp = !request.hasExplicitDimensions()
                        && request.getCustomDpi() <= 0
                        && Math.abs(request.getScaleRatio() - 1.0f) < 0.005f;
                return new ResolutionApplyResult(wasNoOp, plan, null, "", plan.getWarningMessage());
            }
            case APP_PUBLIC_CONFIG, VENDOR_APP_SCALE, VERIFIED_COMPAT_SCALE, VENDOR_PRIVATE_SCALE -> {
                TierHandler handler = tierHandlers.get(tier);
                if (handler == null) {
                    return new ResolutionApplyResult(false, plan, null, "", "Handler unavailable for " + tier);
                }
                ExecResult res = handler.apply(request, plan);
                if (res != null && res.isOk()) {
                    if (request.getPackageName() != null) {
                        activeAppOverrides.put(request.getPackageName(), tier);
                    }
                    return new ResolutionApplyResult(true, plan, null, plan.getPlannedCommand(), res.getStdout());
                }
                return new ResolutionApplyResult(
                        false, plan, null, plan.getPlannedCommand(),
                        res != null ? res.getError() : "null_tier_handler_result");
            }
            case ANDROID_GAME_MODE_DOWNSCALE -> {
                Optional<PermissionBackend> backendOpt = backendManager.selectBestFor(
                        BackendCapability.GAME_MODE_CMD, BackendCapability.SHELL_EXEC);
                if (backendOpt.isEmpty()) {
                    return new ResolutionApplyResult(
                            false, plan, null, plan.getPlannedCommand(),
                            "No already-granted GAME_MODE_CMD backend connected");
                }
                String cmd = plan.getPlannedCommand();
                ExecResult exec = backendOpt.get().executeShell(cmd, DEFAULT_CMD_TIMEOUT_MS);
                if (!exec.isOk()) {
                    return new ResolutionApplyResult(
                            false, plan, null, cmd,
                            exec.getError() != null ? exec.getError() : "cmd_game_failed");
                }
                activeAppOverrides.put(request.getPackageName(), tier);
                return new ResolutionApplyResult(
                        true, plan, null, cmd,
                        "Applied Android Game Mode per-app downscale (effective on next launch)");
            }
            case GLOBAL_WM_LOGICAL_SIZE -> {
                return applyGlobalWmLogicalSize(request, plan);
            }
            default -> {
                return new ResolutionApplyResult(false, plan, null, "", "Unsupported tier: " + tier);
            }
        }
    }

    private ResolutionApplyResult applyGlobalWmLogicalSize(ResolutionRequest request, ResolutionPlan plan) {
        if (plan.getTargetDpi() < MIN_SAFE_DENSITY) {
            return new ResolutionApplyResult(
                    false, plan, null, "",
                    "Rejected unsafe wm density < " + MIN_SAFE_DENSITY + ": " + plan.getTargetDpi());
        }

        Optional<PermissionBackend> backendOpt = backendManager.selectBestFor(
                BackendCapability.WM_DISPLAY_CONTROL, BackendCapability.SHELL_EXEC);
        if (backendOpt.isEmpty()) {
            return new ResolutionApplyResult(
                    false, plan, null, plan.getPlannedCommand(),
                    "No already-granted WM_DISPLAY_CONTROL backend connected");
        }
        PermissionBackend backend = backendOpt.get();
        int displayId = request.getDisplayId();
        String scope = request.getDisplayScope();
        String targetSizeValue = plan.getTargetWidth() + "x" + plan.getTargetHeight();
        boolean applyDensity = request.getCustomDpi() > 0;

        // 1. Mandatory durable pre-mutation snapshot BEFORE any wm write
        try {
            snapshotManager.captureBeforeWrite(scope, "wm", "size", targetSizeValue);
            if (applyDensity) {
                snapshotManager.captureBeforeWrite(
                        scope, "wm", "density", String.valueOf(plan.getTargetDpi()));
            }
        } catch (IOException snapErr) {
            return new ResolutionApplyResult(
                    false, plan, null, plan.getPlannedCommand(),
                    "Refusing wm size write because pre-mutation snapshot failed: " + snapErr.getMessage());
        }

        // 2. Execute wm size (and optional wm density)
        String sizeCmd = buildWmSizeCommand(displayId, plan.getTargetWidth(), plan.getTargetHeight());
        ExecResult sizeRes = backend.executeShell(sizeCmd, DEFAULT_CMD_TIMEOUT_MS);
        if (!sizeRes.isOk()) {
            recoveryManager.restoreScope(scope, RecoveryTrigger.STRATEGY_FAILURE, true);
            return new ResolutionApplyResult(
                    false, plan, null, sizeCmd,
                    "wm size failed: " + sizeRes.getError());
        }

        String executedCmd = sizeCmd;
        if (applyDensity) {
            String densityCmd = buildWmDensityCommand(displayId, plan.getTargetDpi());
            ExecResult densityRes = backend.executeShell(densityCmd, DEFAULT_CMD_TIMEOUT_MS);
            if (!densityRes.isOk()) {
                recoveryManager.restoreScope(scope, RecoveryTrigger.STRATEGY_FAILURE, true);
                return new ResolutionApplyResult(
                        false, plan, null, densityCmd,
                        "wm density failed (rolled back wm size): " + densityRes.getError());
            }
            executedCmd = sizeCmd + " && " + densityCmd;
        }

        // 3. Arm mandatory 15-second confirmation & automatic rollback session
        String sessionId = "wm-" + displayId + "-" + sessionCounter.incrementAndGet();
        WmConfirmSession session = new WmConfirmSession(
                sessionId,
                displayId,
                scope,
                recoveryManager,
                clock,
                () -> {
                    synchronized (ResolutionEngine.this) {
                        activeWmSessions.remove(displayId);
                    }
                });
        activeWmSessions.put(displayId, session);
        if (countdownExecutor != null) {
            session.startCountdown(WmConfirmSession.DEFAULT_COUNTDOWN_MS, countdownExecutor);
        } else {
            session.startCountdown(WmConfirmSession.DEFAULT_COUNTDOWN_MS);
        }

        return new ResolutionApplyResult(
                true,
                plan,
                session,
                executedCmd,
                "Applied logical wm override; confirm within 15s or automatic rollback will restore baseline.");
    }

    /**
     * Resets a per-app Android Game Mode override ({@code cmd game reset <pkg>}).
     */
    public synchronized ExecResult resetAppResolution(String packageName) {
        validatePackageName(packageName);
        ResolutionTier tier = activeAppOverrides.remove(packageName);
        if (tier != null && tierHandlers.containsKey(tier)) {
            return tierHandlers.get(tier).reset(ResolutionRequest.builder().packageName(packageName).build());
        }
        Optional<PermissionBackend> backend = backendManager.selectBestFor(
                BackendCapability.GAME_MODE_CMD, BackendCapability.SHELL_EXEC);
        if (backend.isEmpty()) {
            return ExecResult.failure(BackendId.SHIZUKU, "No GAME_MODE_CMD backend connected", 0L);
        }
        return backend.get().executeShell(buildCmdGameResetCommand(packageName), DEFAULT_CMD_TIMEOUT_MS);
    }

    /**
     * Restores global {@code wm size} / {@code wm density} on a single {@code displayId} via
     * {@link RecoveryManager} without affecting other displays.
     */
    public synchronized RecoveryReport restoreDisplayResolution(int displayId, RecoveryTrigger trigger) {
        WmConfirmSession existing = activeWmSessions.remove(displayId);
        if (existing != null && existing.isActive()) {
            return existing.cancelAndRestore();
        }
        return recoveryManager.restoreScope("resolution:display:" + displayId, trigger, true);
    }

    public synchronized Map<String, ResolutionTier> getActiveAppOverrides() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(activeAppOverrides));
    }

    // -------------------------------------------------------------------------
    // Verified Command Builders, Math & Bounds Validation
    // -------------------------------------------------------------------------

    /**
     * Computes aspect-ratio-preserving, even-pixel-rounded target dimensions.
     * Example: {@code 1440 x 3168 @ 0.75 -> 1080 x 2376}.
     */
    public static ScaledDimensions computeScaledDimensions(
            int nativeWidth,
            int nativeHeight,
            float scaleRatio,
            int customWidth,
            int customHeight,
            boolean preserveAspectRatio) {
        if (nativeWidth < MIN_SAFE_DIMENSION_PX || nativeHeight < MIN_SAFE_DIMENSION_PX) {
            throw new IllegalArgumentException("Invalid native dimensions: " + nativeWidth + "x" + nativeHeight);
        }
        int outW;
        int outH;

        if (customWidth > 0 && customHeight > 0) {
            if (preserveAspectRatio) {
                double scaleW = (double) customWidth / nativeWidth;
                double scaleH = (double) customHeight / nativeHeight;
                double uniform = Math.min(scaleW, scaleH);
                outW = roundEven(nativeWidth * uniform);
                outH = roundEven(nativeHeight * uniform);
            } else {
                outW = roundEven(customWidth);
                outH = roundEven(customHeight);
            }
        } else if (customWidth > 0) {
            outW = roundEven(customWidth);
            outH = preserveAspectRatio
                    ? roundEven(outW * ((double) nativeHeight / nativeWidth))
                    : roundEven(nativeHeight);
        } else if (customHeight > 0) {
            outH = roundEven(customHeight);
            outW = preserveAspectRatio
                    ? roundEven(outH * ((double) nativeWidth / nativeHeight))
                    : roundEven(nativeWidth);
        } else {
            outW = roundEven(nativeWidth * (double) scaleRatio);
            outH = roundEven(nativeHeight * (double) scaleRatio);
        }

        if (outW < MIN_SAFE_DIMENSION_PX || outH < MIN_SAFE_DIMENSION_PX) {
            throw new IllegalArgumentException(
                    "Computed dimensions below safe minimum (" + MIN_SAFE_DIMENSION_PX + "px): " + outW + "x" + outH);
        }
        if (outW > nativeWidth * 2 || outH > nativeHeight * 2) {
            throw new IllegalArgumentException(
                    "Computed dimensions exceed safe upper bound (2x native): " + outW + "x" + outH);
        }

        float effectiveScale = (float) outW / (float) nativeWidth;
        return new ScaledDimensions(outW, outH, effectiveScale);
    }

    public static int roundEven(double raw) {
        return Math.max(2, (int) (Math.round(raw / 2.0) * 2L));
    }

    /**
     * Resolves and strictly enforces AOSP {@code WindowManagerShellCommand} density lower bound
     * ({@code density >= 72}).
     */
    public static int resolveAndValidateTargetDpi(int nativeDpi, int customDpi, float effectiveScale) {
        if (customDpi < 0) {
            throw new IllegalArgumentException("customDpi cannot be negative: " + customDpi);
        }
        if (customDpi > 0) {
            if (customDpi < MIN_SAFE_DENSITY) {
                throw new IllegalArgumentException(
                        "wm density must be >= " + MIN_SAFE_DENSITY + " (AOSP WindowManagerShellCommand); got " + customDpi);
            }
            return customDpi;
        }
        int scaled = Math.round(nativeDpi * effectiveScale);
        if (scaled < MIN_SAFE_DENSITY) {
            throw new IllegalArgumentException(
                    "Computed scaled density (" + scaled + ") is below safe minimum " + MIN_SAFE_DENSITY);
        }
        return scaled;
    }

    /**
     * Clamps and snaps a downscale ratio into AOSP's discrete validated {@code cmd game set}
     * scale set ({@code 0.5, 0.55, 0.6, 0.65, 0.7, 0.75, 0.8, 0.85, 0.9} or {@code "disable"}).
     */
    public static String formatValidatedGameDownscale(float ratio) {
        if (Float.isNaN(ratio) || Float.isInfinite(ratio) || ratio <= 0f || ratio >= GAME_DOWNSCALE_DISABLE_THRESHOLD) {
            return "disable";
        }
        float clamped = Math.max(GAME_DOWNSCALE_MIN, Math.min(GAME_DOWNSCALE_MAX, ratio));
        int hundredths = Math.round(clamped * 20.0f) * 5; // discrete 0.05 steps in [50..90]
        if (hundredths % 10 == 0) {
            return String.format(Locale.US, "0.%d", hundredths / 10);
        }
        return String.format(Locale.US, "0.%02d", hundredths);
    }

    /**
     * Builds an atomic, validated {@code cmd game set} command honoring the exact Android 13 vs
     * Android 14+ grammar split verified against AOSP {@code GameManagerShellCommand.java}:
     * <ul>
     *   <li>API 33 (Android 13): {@code cmd game set --mode performance --downscale 0.7 <pkg>}</li>
     *   <li>API 34+ (Android 14+): {@code cmd game set --mode 2 --downscale 0.7 <pkg>}</li>
     * </ul>
     */
    public static String buildCmdGameSetCommand(
            int sdkInt,
            String packageName,
            Float downscaleRatio,
            Integer fpsCap,
            String modeName) {
        if (sdkInt < 33) {
            throw new IllegalArgumentException("cmd game set requires Android 13+ (API 33+); got API " + sdkInt);
        }
        validatePackageName(packageName);

        String normalizedMode = modeName != null ? modeName.trim().toLowerCase(Locale.US) : "performance";
        String modeArg;
        if (sdkInt == 33) {
            // Android 13 requires word mode (performance | battery)
            modeArg = ("battery".equals(normalizedMode) || "3".equals(normalizedMode))
                    ? "battery"
                    : "performance";
        } else {
            // Android 14+ uses numeric game mode constants (1=standard, 2=performance, 3=battery, 4=custom)
            modeArg = switch (normalizedMode) {
                case "standard", "1" -> "1";
                case "battery", "3" -> "3";
                case "custom", "4" -> "4";
                default -> "2";
            };
        }

        StringBuilder cmd = new StringBuilder("cmd game set --mode ").append(modeArg);
        if (downscaleRatio != null) {
            cmd.append(" --downscale ").append(formatValidatedGameDownscale(downscaleRatio));
        }
        if (fpsCap != null && fpsCap > 0) {
            cmd.append(" --fps ").append(fpsCap);
        }
        cmd.append(' ').append(packageName);
        return cmd.toString();
    }

    public static String buildCmdGameResetCommand(String packageName) {
        validatePackageName(packageName);
        return "cmd game reset " + packageName;
    }

    public static String buildWmSizeCommand(int displayId, int width, int height) {
        String base = "wm size " + width + "x" + height;
        return displayId == ResolutionRequest.DEFAULT_DISPLAY_ID ? base : (base + " -d " + displayId);
    }

    public static String buildWmSizeResetCommand(int displayId) {
        return displayId == ResolutionRequest.DEFAULT_DISPLAY_ID
                ? "wm size reset"
                : ("wm size reset -d " + displayId);
    }

    public static String buildWmDensityCommand(int displayId, int dpi) {
        if (dpi < MIN_SAFE_DENSITY) {
            throw new IllegalArgumentException("wm density must be >= " + MIN_SAFE_DENSITY + ": " + dpi);
        }
        String base = "wm density " + dpi;
        return displayId == ResolutionRequest.DEFAULT_DISPLAY_ID ? base : (base + " -d " + displayId);
    }

    public static String buildWmDensityResetCommand(int displayId) {
        return displayId == ResolutionRequest.DEFAULT_DISPLAY_ID
                ? "wm density reset"
                : ("wm density reset -d " + displayId);
    }

    /**
     * Creates a {@link StateAccess.StateWriter} adapter translating {@link RecoveryManager}'s
     * {@code wm/size} and {@code wm/density} restore operations into exact {@code wm} shell commands
     * on the targeted display ID.
     */
    public static StateAccess.StateWriter createWmRecoveryStateWriter(BackendManager backendManager) {
        Objects.requireNonNull(backendManager, "backendManager");
        return new StateAccess.StateWriter() {
            @Override
            public StateAccess.WriteResult write(String scope, String namespace, String key, String value) {
                if (!"wm".equals(namespace)) {
                    return StateAccess.WriteResult.failed("Unsupported namespace for WM writer: " + namespace);
                }
                int displayId = parseDisplayIdFromScope(scope);
                Optional<PermissionBackend> backend = backendManager.selectBestFor(
                        BackendCapability.WM_DISPLAY_CONTROL, BackendCapability.SHELL_EXEC);
                if (backend.isEmpty()) {
                    return StateAccess.WriteResult.failed("No WM_DISPLAY_CONTROL backend connected");
                }
                String cmd;
                if ("size".equals(key)) {
                    cmd = (value == null || value.isEmpty() || "reset".equalsIgnoreCase(value))
                            ? buildWmSizeResetCommand(displayId)
                            : ("wm size " + value + (displayId == 0 ? "" : (" -d " + displayId)));
                } else if ("density".equals(key)) {
                    cmd = (value == null || value.isEmpty() || "reset".equalsIgnoreCase(value))
                            ? buildWmDensityResetCommand(displayId)
                            : buildWmDensityCommand(displayId, Integer.parseInt(value.trim()));
                } else {
                    return StateAccess.WriteResult.failed("Unsupported wm key: " + key);
                }
                ExecResult res = backend.get().executeShell(cmd, DEFAULT_CMD_TIMEOUT_MS);
                return res.isOk() ? StateAccess.WriteResult.ok() : StateAccess.WriteResult.failed(res.getError());
            }

            @Override
            public StateAccess.WriteResult delete(String scope, String namespace, String key) {
                if (!"wm".equals(namespace)) {
                    return StateAccess.WriteResult.failed("Unsupported namespace for WM writer: " + namespace);
                }
                int displayId = parseDisplayIdFromScope(scope);
                Optional<PermissionBackend> backend = backendManager.selectBestFor(
                        BackendCapability.WM_DISPLAY_CONTROL, BackendCapability.SHELL_EXEC);
                if (backend.isEmpty()) {
                    return StateAccess.WriteResult.failed("No WM_DISPLAY_CONTROL backend connected");
                }
                String cmd;
                if ("size".equals(key)) {
                    cmd = buildWmSizeResetCommand(displayId);
                } else if ("density".equals(key)) {
                    cmd = buildWmDensityResetCommand(displayId);
                } else {
                    return StateAccess.WriteResult.failed("Unsupported wm key: " + key);
                }
                ExecResult res = backend.get().executeShell(cmd, DEFAULT_CMD_TIMEOUT_MS);
                return res.isOk() ? StateAccess.WriteResult.ok() : StateAccess.WriteResult.failed(res.getError());
            }
        };
    }

    private static int parseDisplayIdFromScope(String scope) {
        if (scope == null) {
            return 0;
        }
        String prefix = "resolution:display:";
        if (scope.startsWith(prefix)) {
            try {
                return Integer.parseInt(scope.substring(prefix.length()).trim());
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }

    private static void validatePackageName(String packageName) {
        if (packageName == null || !PACKAGE_NAME_PATTERN.matcher(packageName).matches()) {
            throw new IllegalArgumentException("Invalid Android package name: " + packageName);
        }
    }
}
