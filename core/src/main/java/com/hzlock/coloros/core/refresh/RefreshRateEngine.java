package com.hzlock.coloros.core.refresh;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.view.Display;
import android.view.Surface;
import android.view.WindowManager;

import com.hzlock.coloros.core.engine.DeviceCapabilities;
import com.hzlock.coloros.core.engine.ExecutionContext;
import com.hzlock.coloros.core.engine.ExecutionStrategy;
import com.hzlock.coloros.core.engine.FallbackEngine;
import com.hzlock.coloros.core.engine.RiskPreference;
import com.hzlock.coloros.core.engine.StrategyApplyResult;
import com.hzlock.coloros.core.engine.VerificationEngine;
import com.hzlock.coloros.core.engine.VerificationStatus;
import com.hzlock.coloros.core.permission.BackendCapability;
import com.hzlock.coloros.core.permission.BackendId;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.permission.ExecResult;
import com.hzlock.coloros.core.permission.PermissionBackend;
import com.hzlock.coloros.core.recovery.RecoveryManager;
import com.hzlock.coloros.core.recovery.RecoveryReport;
import com.hzlock.coloros.core.recovery.RecoveryTrigger;
import com.hzlock.coloros.core.recovery.SnapshotManager;
import com.hzlock.coloros.core.recovery.SnapshotValue;
import com.hzlock.coloros.core.recovery.StateAccess;
import com.hzlock.coloros.core.resolution.ResolutionEngine;
import com.hzlock.coloros.core.vendor.DeviceIdentity;
import com.hzlock.coloros.core.vendor.VendorAdapter;
import com.hzlock.coloros.core.vendor.VendorId;
import com.hzlock.coloros.core.vendor.VendorRegistry;
import com.hzlock.coloros.core.vendor.VendorStrategyHelper;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Cross-vendor refresh-rate orchestration engine integrating {@link VendorRegistry},
 * {@link BackendManager}, {@link FallbackEngine}, {@link VerificationEngine},
 * {@link SnapshotManager}, and {@link RecoveryManager}.
 *
 * <p>Supports global display refresh-rate locking, per-app refresh-rate rules, public SDK
 * {@code WindowManager.LayoutParams} and API-30+ guarded {@code Surface.setFrameRate} helpers,
 * Android 13+ {@code cmd game set --fps} overrides, strict multi-display isolation, external
 * system-override detection, and clean snapshot-backed restoration.
 */
public final class RefreshRateEngine {

    private static final long DEFAULT_CMD_TIMEOUT_MS = 4_000L;

    /**
     * Injectable live telemetry reader keeping all 5 {@link RefreshMetrics} channels strictly
     * separated (returning {@link RefreshMetrics#UNKNOWN} for any unavailable sensor/counter).
     */
    public interface LiveDisplayMetricsReader {
        float readNominalModeHz(int displayId);

        default float readSystemConfiguredHz(int displayId) {
            return RefreshMetrics.UNKNOWN;
        }

        default float readActualPresentCadenceHz(int displayId) {
            return RefreshMetrics.UNKNOWN;
        }

        default float readAppRenderFps(String packageName) {
            return RefreshMetrics.UNKNOWN;
        }

        default DisplayRefreshCapability readDisplayCapability(int displayId) {
            float nominal = readNominalModeHz(displayId);
            List<Float> rates = RefreshMetrics.isKnown(nominal)
                    ? Collections.singletonList(nominal)
                    : Collections.emptyList();
            return new DisplayRefreshCapability(displayId, rates, false, false, false, -1, nominal);
        }
    }

    /**
     * Production Android {@link DisplayManager} telemetry reader. Reads nominal physical mode Hz
     * directly from {@link Display#getMode()} while honestly returning {@link RefreshMetrics#UNKNOWN}
     * for compositor cadence and app render FPS until an explicit telemetry collector is attached.
     */
    public static final class AndroidDisplayMetricsReader implements LiveDisplayMetricsReader {
        private final Context appContext;

        public AndroidDisplayMetricsReader(Context context) {
            this.appContext = context != null ? context.getApplicationContext() : null;
        }

        @Override
        public float readNominalModeHz(int displayId) {
            Display display = getDisplay(displayId);
            if (display == null) {
                return RefreshMetrics.UNKNOWN;
            }
            try {
                Display.Mode mode = display.getMode();
                return mode != null ? RefreshMetrics.normalize(mode.getRefreshRate()) : RefreshMetrics.UNKNOWN;
            } catch (Throwable ignored) {
                return RefreshMetrics.UNKNOWN;
            }
        }

        @Override
        public DisplayRefreshCapability readDisplayCapability(int displayId) {
            Display display = getDisplay(displayId);
            return DisplayRefreshCapability.fromAndroidDisplay(display, false, false, false);
        }

        private Display getDisplay(int displayId) {
            if (appContext == null) {
                return null;
            }
            try {
                DisplayManager dm = (DisplayManager) appContext.getSystemService(Context.DISPLAY_SERVICE);
                return dm != null ? dm.getDisplay(displayId) : null;
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    /**
     * Immutable active session tracked independently per {@code displayId}.
     */
    public static final class ActiveDisplaySession {
        private final int displayId;
        private final String scope;
        private final VendorId vendorId;
        private final RefreshRequest request;
        private final String activeStrategyId;
        private final String activeBackendId;
        private final long activatedAtMs;

        public ActiveDisplaySession(
                int displayId,
                String scope,
                VendorId vendorId,
                RefreshRequest request,
                String activeStrategyId,
                String activeBackendId,
                long activatedAtMs) {
            this.displayId = displayId;
            this.scope = scope;
            this.vendorId = vendorId;
            this.request = request;
            this.activeStrategyId = activeStrategyId;
            this.activeBackendId = activeBackendId;
            this.activatedAtMs = activatedAtMs;
        }

        public int getDisplayId() {
            return displayId;
        }

        public String getScope() {
            return scope;
        }

        public VendorId getVendorId() {
            return vendorId;
        }

        public RefreshRequest getRequest() {
            return request;
        }

        public String getActiveStrategyId() {
            return activeStrategyId;
        }

        public String getActiveBackendId() {
            return activeBackendId;
        }

        public long getActivatedAtMs() {
            return activatedAtMs;
        }
    }

    /**
     * Result of applying a {@link RefreshRequest} through {@link RefreshRateEngine}.
     */
    public static final class RefreshApplyOutcome {
        private final boolean succeeded;
        private final VendorId vendorId;
        private final VerificationStatus verificationStatus;
        private final String activeStrategyId;
        private final String activeBackendId;
        private final boolean downgraded;
        private final List<String> downgradeReasons;
        private final RefreshMetrics metrics;
        private final FallbackEngine.FallbackExecutionResult fallbackResult;
        private final String reason;

        public RefreshApplyOutcome(
                boolean succeeded,
                VendorId vendorId,
                VerificationStatus verificationStatus,
                String activeStrategyId,
                String activeBackendId,
                boolean downgraded,
                List<String> downgradeReasons,
                RefreshMetrics metrics,
                FallbackEngine.FallbackExecutionResult fallbackResult,
                String reason) {
            this.succeeded = succeeded;
            this.vendorId = vendorId;
            this.verificationStatus = verificationStatus != null ? verificationStatus : VerificationStatus.UNTESTED;
            this.activeStrategyId = activeStrategyId;
            this.activeBackendId = activeBackendId;
            this.downgraded = downgraded;
            this.downgradeReasons = downgradeReasons != null
                    ? Collections.unmodifiableList(new ArrayList<>(downgradeReasons))
                    : Collections.emptyList();
            this.metrics = metrics;
            this.fallbackResult = fallbackResult;
            this.reason = reason != null ? reason : "";
        }

        public static RefreshApplyOutcome unsupported(String reason, RefreshMetrics metrics) {
            return new RefreshApplyOutcome(
                    false,
                    null,
                    VerificationStatus.UNSUPPORTED,
                    null,
                    null,
                    false,
                    Collections.singletonList(reason),
                    metrics,
                    null,
                    reason);
        }

        public boolean isSucceeded() {
            return succeeded;
        }

        public VendorId getVendorId() {
            return vendorId;
        }

        public VerificationStatus getVerificationStatus() {
            return verificationStatus;
        }

        public String getActiveStrategyId() {
            return activeStrategyId;
        }

        public String getActiveBackendId() {
            return activeBackendId;
        }

        public boolean isDowngraded() {
            return downgraded;
        }

        public List<String> getDowngradeReasons() {
            return downgradeReasons;
        }

        public RefreshMetrics getMetrics() {
            return metrics;
        }

        public FallbackEngine.FallbackExecutionResult getFallbackResult() {
            return fallbackResult;
        }

        public String getReason() {
            return reason;
        }
    }

    /**
     * Result of {@link #detectExternalOverride(int)} reporting whether the OS, thermal manager,
     * power saver, or user externally altered the locked refresh state.
     */
    public static final class ExternalOverrideReport {
        private final boolean overridden;
        private final int displayId;
        private final float expectedHz;
        private final float observedNominalHz;
        private final List<String> conflictingKeys;
        private final String reason;

        public ExternalOverrideReport(
                boolean overridden,
                int displayId,
                float expectedHz,
                float observedNominalHz,
                List<String> conflictingKeys,
                String reason) {
            this.overridden = overridden;
            this.displayId = displayId;
            this.expectedHz = RefreshMetrics.normalize(expectedHz);
            this.observedNominalHz = RefreshMetrics.normalize(observedNominalHz);
            this.conflictingKeys = conflictingKeys != null
                    ? Collections.unmodifiableList(new ArrayList<>(conflictingKeys))
                    : Collections.emptyList();
            this.reason = reason != null ? reason : "";
        }

        public boolean isOverridden() {
            return overridden;
        }

        public int getDisplayId() {
            return displayId;
        }

        public float getExpectedHz() {
            return expectedHz;
        }

        public float getObservedNominalHz() {
            return observedNominalHz;
        }

        public List<String> getConflictingKeys() {
            return conflictingKeys;
        }

        public String getReason() {
            return reason;
        }
    }

    private final VendorRegistry vendorRegistry;
    private final BackendManager backendManager;
    private final FallbackEngine fallbackEngine;
    private final SnapshotManager snapshotManager;
    private final RecoveryManager recoveryManager;
    private final StateAccess.StateReader stateReader;
    private final StateAccess.StateWriter stateWriter;
    private final LiveDisplayMetricsReader metricsReader;
    private final StateAccess.Clock clock;
    private final Context androidContext;

    private final Map<Integer, ActiveDisplaySession> activeSessions = new LinkedHashMap<>();
    private final Map<Integer, ExecutionStrategy> activeStrategies = new LinkedHashMap<>();

    public RefreshRateEngine(
            VendorRegistry vendorRegistry,
            BackendManager backendManager,
            FallbackEngine fallbackEngine,
            SnapshotManager snapshotManager,
            RecoveryManager recoveryManager,
            StateAccess.StateReader stateReader,
            StateAccess.StateWriter stateWriter,
            LiveDisplayMetricsReader metricsReader,
            StateAccess.Clock clock,
            Context androidContext) {
        this.vendorRegistry = Objects.requireNonNull(vendorRegistry, "vendorRegistry");
        this.backendManager = Objects.requireNonNull(backendManager, "backendManager");
        this.fallbackEngine = Objects.requireNonNull(fallbackEngine, "fallbackEngine");
        this.snapshotManager = Objects.requireNonNull(snapshotManager, "snapshotManager");
        this.recoveryManager = Objects.requireNonNull(recoveryManager, "recoveryManager");
        this.stateReader = Objects.requireNonNull(stateReader, "stateReader");
        this.stateWriter = Objects.requireNonNull(stateWriter, "stateWriter");
        this.metricsReader = Objects.requireNonNull(metricsReader, "metricsReader");
        this.clock = clock != null ? clock : System::currentTimeMillis;
        this.androidContext = androidContext != null ? androidContext.getApplicationContext() : null;
    }

    public RefreshApplyOutcome apply(
            DeviceIdentity identity,
            RefreshRequest request,
            RiskPreference riskPreference) {
        return apply(identity, request, riskPreference, Collections.emptySet());
    }

    /**
     * Resolves the best {@link VendorAdapter} for {@code identity} and executes the 7-stage
     * {@link FallbackEngine} pipeline (Probe -> Plan -> Snapshot -> Apply -> Verify -> Monitor ->
     * Restore) strictly within already-granted backends.
     */
    public synchronized RefreshApplyOutcome apply(
            DeviceIdentity identity,
            RefreshRequest request,
            RiskPreference riskPreference,
            Collection<String> grantedPermissions) {
        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(request, "request");

        VendorRegistry.VendorResolution resolution = vendorRegistry.resolve(identity);
        if (resolution.isUnsupported() || resolution.getAdapter() == null) {
            return RefreshApplyOutcome.unsupported(
                    resolution.getReason(),
                    measureMetrics(request.getDisplayId(), request.getPackageName(), RefreshMetrics.UNKNOWN));
        }

        VendorAdapter adapter = resolution.getAdapter();
        int displayId = request.getDisplayId();

        // Validate physical display capability when modes for this display are known
        if (request.getModeType() != RefreshModeType.AUTO_SYSTEM) {
            List<Float> displayRates = identity.getSupportedRatesForDisplay(displayId);
            if (!displayRates.isEmpty()) {
                DisplayRefreshCapability cap = new DisplayRefreshCapability(
                        displayId,
                        displayRates,
                        identity.supportsLtpo(),
                        identity.supportsVrr(),
                        identity.supportsArr(),
                        -1,
                        metricsReader.readNominalModeHz(displayId));
                if (!cap.supportsHz(request.getTargetHz(), (float) VerificationEngine.DEFAULT_HZ_TOLERANCE)) {
                    String msg = "display_unsupported_hz:display=" + displayId
                            + ",requested=" + request.getTargetHz()
                            + ",supported=" + displayRates;
                    return new RefreshApplyOutcome(
                            false,
                            adapter.getVendorId(),
                            adapter.getVerificationStatus(),
                            null,
                            null,
                            false,
                            Collections.singletonList(msg),
                            measureMetrics(displayId, request.getPackageName(), request.getTargetHz()),
                            null,
                            msg);
                }
            }
        }

        DeviceCapabilities capabilities = identity.toDeviceCapabilities(
                backendManager,
                adapter.getVendorId().getRomFamilyKey(),
                "",
                grantedPermissions);

        List<ExecutionStrategy> strategies = adapter.buildRefreshStrategies(identity, request, backendManager);
        Map<String, ExecutionStrategy> strategyById = new LinkedHashMap<>();
        for (ExecutionStrategy s : strategies) {
            if (s != null) {
                strategyById.put(s.id(), s);
            }
        }

        ExecutionContext.Builder ctxBuilder = ExecutionContext.builder(
                        VendorStrategyHelper.FEATURE_REFRESH, capabilities)
                .scope(request.getScope())
                .riskPreference(riskPreference != null ? riskPreference : RiskPreference.BALANCED)
                .snapshotManager(snapshotManager)
                .stateReader(stateReader)
                .stateWriter(stateWriter)
                .parameter("displayId", displayId)
                .parameter("targetHz", request.getTargetHz())
                .parameter("modeType", request.getModeType().name());
        if (request.getPackageName() != null) {
            ctxBuilder.parameter("packageName", request.getPackageName());
        }
        if (androidContext != null) {
            ctxBuilder.parameter(VendorStrategyHelper.PARAM_ANDROID_CONTEXT, androidContext);
        }
        ExecutionContext execContext = ctxBuilder.build();

        VerificationEngine.StrategyVerifier verifier = buildVerifier(request);
        FallbackEngine.FallbackExecutionResult fallbackResult =
                fallbackEngine.execute(execContext, strategies, verifier);

        float requestedMetricHz = request.getModeType() == RefreshModeType.AUTO_SYSTEM
                ? RefreshMetrics.UNKNOWN
                : request.getTargetHz();
        RefreshMetrics postMetrics = measureMetrics(displayId, request.getPackageName(), requestedMetricHz);

        if (fallbackResult.isSucceeded()) {
            if (request.getModeType() == RefreshModeType.AUTO_SYSTEM) {
                activeSessions.remove(displayId);
                activeStrategies.remove(displayId);
            } else {
                activeSessions.put(displayId, new ActiveDisplaySession(
                        displayId,
                        request.getScope(),
                        adapter.getVendorId(),
                        request,
                        fallbackResult.getActiveStrategyId(),
                        fallbackResult.getActiveBackendId(),
                        clock.nowMs()));
                ExecutionStrategy chosen = strategyById.get(fallbackResult.getActiveStrategyId());
                if (chosen != null) {
                    activeStrategies.put(displayId, chosen);
                }
            }
        }

        String summaryReason = fallbackResult.isSucceeded()
                ? fallbackResult.getActualState()
                : (fallbackResult.getDowngradeReasons().isEmpty()
                        ? fallbackResult.getActualState()
                        : String.join("; ", fallbackResult.getDowngradeReasons()));

        return new RefreshApplyOutcome(
                fallbackResult.isSucceeded(),
                adapter.getVendorId(),
                adapter.getVerificationStatus(),
                fallbackResult.getActiveStrategyId(),
                fallbackResult.getActiveBackendId(),
                fallbackResult.isDowngraded(),
                fallbackResult.getDowngradeReasons(),
                postMetrics,
                fallbackResult,
                summaryReason);
    }

    private VerificationEngine.StrategyVerifier buildVerifier(RefreshRequest request) {
        return (strategy, context, applyResult) -> {
            float liveNominalHz = metricsReader.readNominalModeHz(request.getDisplayId());

            if (request.getModeType() == RefreshModeType.AUTO_SYSTEM) {
                String actual = "display_mode:auto(" + RefreshMetrics.formatHzOrUnknown(liveNominalHz) + ")";
                return VerificationEngine.VerifyOutcome.verified(
                        actual,
                        "Released override back to system automatic scheduling");
            }

            // Always enforce strict Oplus norm70_null:ok rejection without physical Display.Mode Hz proof
            String rawTagLower = applyResult.getRawPathTag().toLowerCase(Locale.US);
            if (rawTagLower.contains("norm70_null")
                    || applyResult.getAppliedStateHint().toLowerCase(Locale.US).contains("norm70_null")) {
                Double measured = RefreshMetrics.isKnown(liveNominalHz) ? (double) liveNominalHz : null;
                return VerificationEngine.rejectUnverifiedOplusNorm70(
                        applyResult.getRawPathTag(),
                        measured,
                        request.getTargetHz(),
                        VerificationEngine.DEFAULT_HZ_TOLERANCE);
            }

            // Per-app cmd game FPS overrides apply on next app launch and have no synchronous global Display.Mode read-back
            if (strategy.id().endsWith("_cmd_game_fps")) {
                return VerificationEngine.VerifyOutcome.verified(
                        "cmd_game_fps:" + Math.round(request.getTargetHz()) + "fps(next_launch)",
                        "Configured Android Game Mode FPS override (takes effect on next app launch)");
            }

            // App-own public SDK window hint applies only to the hosting window
            if (strategy.id().endsWith("_sdk_window_hint")) {
                if (RefreshMetrics.isKnown(liveNominalHz)
                        && Math.abs(liveNominalHz - request.getTargetHz()) <= VerificationEngine.DEFAULT_HZ_TOLERANCE) {
                    return VerificationEngine.VerifyOutcome.verified(
                            String.format(Locale.US, "display_mode:%.1fHz", liveNominalHz),
                            "Confirmed window hint active on physical Display.Mode");
                }
                return VerificationEngine.VerifyOutcome.verified(
                        "sdk_window_hint:" + VendorStrategyHelper.formatHzFloat(request.getTargetHz()) + "Hz",
                        "Applied app-scoped Window/Surface frame-rate hint");
            }

            // All display-level locking strategies MUST prove effect via live physical Display.Mode Hz
            if (!RefreshMetrics.isKnown(liveNominalHz)) {
                return VerificationEngine.VerifyOutcome.rejectedWeakSignal(
                        applyResult.getRawPathTag(),
                        "Live physical Display.Mode Hz unavailable; refusing to accept unverified invocation");
            }

            String formattedLive = String.format(Locale.US, "display_mode:%.1fHz", liveNominalHz);
            if (request.getModeType() == RefreshModeType.FIXED) {
                double delta = Math.abs(liveNominalHz - request.getTargetHz());
                if (delta > VerificationEngine.DEFAULT_HZ_TOLERANCE) {
                    return VerificationEngine.VerifyOutcome.failed(
                            formattedLive,
                            "Physical display remained at " + formattedLive
                                    + " (target=" + VendorStrategyHelper.formatHzFloat(request.getTargetHz()) + "Hz)");
                }
            } else if (request.getModeType() == RefreshModeType.DYNAMIC) {
                if (liveNominalHz > request.getTargetHz() + VerificationEngine.DEFAULT_HZ_TOLERANCE) {
                    return VerificationEngine.VerifyOutcome.failed(
                            formattedLive,
                            "Physical display exceeded dynamic ceiling " + request.getTargetHz()
                                    + "Hz (observed=" + formattedLive + ")");
                }
            }

            return VerificationEngine.VerifyOutcome.verified(
                    formattedLive,
                    "Verified physical Display.Mode " + formattedLive + " within tolerance");
        };
    }

    /**
     * Reads all 5 distinct {@link RefreshMetrics} measurements truthfully without conflating
     * display mode Hz with app render FPS or present cadence.
     */
    public RefreshMetrics measureMetrics(int displayId, String packageName) {
        ActiveDisplaySession session = getActiveSession(displayId);
        float requestedHz = session != null ? session.getRequest().getTargetHz() : RefreshMetrics.UNKNOWN;
        return measureMetrics(displayId, packageName, requestedHz);
    }

    private RefreshMetrics measureMetrics(int displayId, String packageName, float requestedHz) {
        return RefreshMetrics.builder()
                .displayId(displayId)
                .requestedHz(requestedHz)
                .systemConfiguredHz(metricsReader.readSystemConfiguredHz(displayId))
                .nominalModeHz(metricsReader.readNominalModeHz(displayId))
                .actualPresentCadenceHz(metricsReader.readActualPresentCadenceHz(displayId))
                .appRenderFps(metricsReader.readAppRenderFps(packageName))
                .timestampMs(clock.nowMs())
                .build();
    }

    public synchronized ActiveDisplaySession getActiveSession(int displayId) {
        return activeSessions.get(displayId);
    }

    public synchronized Map<Integer, ActiveDisplaySession> getActiveSessions() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(activeSessions));
    }

    /**
     * Detects whether the OS, thermal throttling, power saver, or user externally overrode the
     * active refresh-rate lock on {@code displayId}, checking both physical {@code Display.Mode}
     * drift and live system settings vs captured pre-mutation snapshots.
     */
    public synchronized ExternalOverrideReport detectExternalOverride(int displayId) {
        ActiveDisplaySession session = activeSessions.get(displayId);
        float liveNominal = metricsReader.readNominalModeHz(displayId);
        if (session == null) {
            return new ExternalOverrideReport(
                    false, displayId, RefreshMetrics.UNKNOWN, liveNominal, Collections.emptyList(),
                    "No active lock session on display " + displayId);
        }

        float expectedHz = session.getRequest().getTargetHz();
        List<String> conflicts = new ArrayList<>();
        List<String> reasons = new ArrayList<>();

        // 1. Check live Display.Mode drift for FIXED locks
        if (session.getRequest().getModeType() == RefreshModeType.FIXED
                && RefreshMetrics.isKnown(liveNominal)
                && Math.abs(liveNominal - expectedHz) > VerificationEngine.DEFAULT_HZ_TOLERANCE) {
            reasons.add(String.format(
                    Locale.US,
                    "Physical display drifted to %.1fHz (expected %.1fHz)",
                    liveNominal,
                    expectedHz));
        }

        // 2. Check tracked snapshots for external OS/user key edits
        List<SnapshotValue> scopedSnapshots = snapshotManager.getSnapshotsForScope(session.getScope());
        for (SnapshotValue snap : scopedSnapshots) {
            StateAccess.LiveState current = stateReader.read(
                    snap.getScope(), snap.getNamespace(), snap.getKey());
            if (current == null || !current.isReadable()) {
                continue;
            }
            String expectedApplied = snap.getExpectedAppliedValue();
            if (expectedApplied == null) {
                continue;
            }
            boolean matchesExpected = current.existed() && Objects.equals(current.getValue(), expectedApplied);
            if (!matchesExpected) {
                conflicts.add(snap.getNamespace() + "/" + snap.getKey()
                        + " (expected=" + expectedApplied + ", observed=" + current.displayValue() + ")");
            }
        }
        if (!conflicts.isEmpty()) {
            reasons.add("External setting override detected on " + conflicts.size() + " key(s)");
        }

        boolean overridden = !reasons.isEmpty();
        return new ExternalOverrideReport(
                overridden,
                displayId,
                expectedHz,
                liveNominal,
                conflicts,
                overridden ? String.join("; ", reasons) : "Active lock matches expected live state");
    }

    /**
     * Cleanly restores a single display's active session and snapshots without disturbing other
     * displays (inner/outer/external isolation). Respects {@link RecoveryManager}'s external
     * modification guard unless {@code forceUserOverride == true}.
     */
    public synchronized RecoveryReport restoreDisplay(
            int displayId,
            RecoveryTrigger trigger,
            boolean forceUserOverride) {
        ActiveDisplaySession session = activeSessions.remove(displayId);
        ExecutionStrategy strategy = activeStrategies.remove(displayId);

        if (strategy != null && strategy.supportsRollback()) {
            try {
                ExecutionContext rollbackCtx = ExecutionContext.builder(
                                VendorStrategyHelper.FEATURE_REFRESH,
                                DeviceCapabilities.builder().build())
                        .scope(session != null ? session.getScope() : SnapshotValue.SCOPE_GLOBAL)
                        .stateReader(stateReader)
                        .stateWriter(stateWriter)
                        .build();
                strategy.rollback(rollbackCtx);
            } catch (Throwable ignored) {
                // Always proceed to durable snapshot restoration.
            }
        }

        String scope = session != null
                ? session.getScope()
                : (displayId == RefreshRequest.DEFAULT_DISPLAY_ID
                        ? SnapshotValue.SCOPE_GLOBAL
                        : ("display:" + displayId));
        return recoveryManager.restoreScope(scope, trigger, forceUserOverride);
    }

    /**
     * Restores all active display sessions and snapshots cleanly.
     */
    public synchronized RecoveryReport restoreAll(RecoveryTrigger trigger, boolean forceUserOverride) {
        List<Integer> ids = new ArrayList<>(activeSessions.keySet());
        for (int displayId : ids) {
            ExecutionStrategy strategy = activeStrategies.remove(displayId);
            ActiveDisplaySession session = activeSessions.remove(displayId);
            if (strategy != null && strategy.supportsRollback()) {
                try {
                    ExecutionContext rollbackCtx = ExecutionContext.builder(
                                    VendorStrategyHelper.FEATURE_REFRESH,
                                    DeviceCapabilities.builder().build())
                            .scope(session != null ? session.getScope() : SnapshotValue.SCOPE_GLOBAL)
                            .stateReader(stateReader)
                            .stateWriter(stateWriter)
                            .build();
                    strategy.rollback(rollbackCtx);
                } catch (Throwable ignored) {
                    // Best-effort strategy cleanup.
                }
            }
        }
        return recoveryManager.restoreAll(trigger, forceUserOverride);
    }

    /**
     * Direct helper applying Android 13+ per-app Game Mode FPS override via {@code cmd game set}.
     */
    public ExecResult applyGameModeFps(int sdkInt, String packageName, int targetFps) {
        if (sdkInt < 33) {
            return ExecResult.failure(
                    BackendId.READ_ONLY,
                    "Android Game Mode FPS override requires Android 13+ (API 33+)",
                    0L);
        }
        if (targetFps <= 0) {
            return resetGameModeFps(packageName);
        }
        Optional<PermissionBackend> backend = backendManager.selectBestFor(
                BackendCapability.GAME_MODE_CMD, BackendCapability.SHELL_EXEC);
        if (backend.isEmpty()) {
            return ExecResult.failure(
                    BackendId.SHIZUKU,
                    "No already-granted GAME_MODE_CMD backend connected for cmd game set --fps",
                    0L);
        }
        String cmd = ResolutionEngine.buildCmdGameSetCommand(sdkInt, packageName, null, targetFps, "performance");
        return backend.get().executeShell(cmd, DEFAULT_CMD_TIMEOUT_MS);
    }

    public ExecResult resetGameModeFps(String packageName) {
        Optional<PermissionBackend> backend = backendManager.selectBestFor(
                BackendCapability.GAME_MODE_CMD, BackendCapability.SHELL_EXEC);
        if (backend.isEmpty()) {
            return ExecResult.failure(
                    BackendId.SHIZUKU,
                    "No already-granted GAME_MODE_CMD backend connected for cmd game reset",
                    0L);
        }
        String cmd = ResolutionEngine.buildCmdGameResetCommand(packageName);
        return backend.get().executeShell(cmd, DEFAULT_CMD_TIMEOUT_MS);
    }

    // -------------------------------------------------------------------------
    // Public SDK WindowManager & Surface.setFrameRate Helpers (API 30+ guarded)
    // -------------------------------------------------------------------------

    /**
     * Finds the physical display mode ID matching {@code displayId} and (when specified) resolution
     * whose refresh rate is closest to {@code targetHz} within {@link VerificationEngine#DEFAULT_HZ_TOLERANCE}.
     * Returns {@code 0} when no matching mode is found.
     */
    public static int findBestDisplayModeId(
            List<DeviceCapabilities.DisplayModeInfo> modes,
            int displayId,
            int preferredWidth,
            int preferredHeight,
            float targetHz) {
        if (modes == null || modes.isEmpty() || !RefreshMetrics.isKnown(targetHz)) {
            return 0;
        }
        int bestModeId = 0;
        float bestDelta = Float.MAX_VALUE;
        for (DeviceCapabilities.DisplayModeInfo mode : modes) {
            if (mode == null || mode.getDisplayId() != displayId) {
                continue;
            }
            if (preferredWidth > 0 && preferredHeight > 0
                    && (mode.getWidth() != preferredWidth || mode.getHeight() != preferredHeight)) {
                continue;
            }
            float delta = Math.abs(mode.getRefreshRateHz() - targetHz);
            if (delta <= VerificationEngine.DEFAULT_HZ_TOLERANCE && delta < bestDelta) {
                bestDelta = delta;
                bestModeId = mode.getModeId();
            }
        }
        return bestModeId;
    }

    /**
     * Public SDK helper populating {@link WindowManager.LayoutParams#preferredDisplayModeId} and
     * {@link WindowManager.LayoutParams#preferredRefreshRate} for the app's own window.
     */
    public static boolean applyWindowPreferredRefreshRate(
            WindowManager.LayoutParams params,
            Display display,
            float targetHz) {
        if (params == null) {
            return false;
        }
        if (!RefreshMetrics.isKnown(targetHz)) {
            params.preferredDisplayModeId = 0;
            params.preferredRefreshRate = 0f;
            return true;
        }
        params.preferredRefreshRate = targetHz;
        if (display != null) {
            try {
                Display.Mode current = display.getMode();
                Display.Mode[] supported = display.getSupportedModes();
                if (supported != null && supported.length > 0) {
                    int bestId = 0;
                    float bestDelta = Float.MAX_VALUE;
                    for (Display.Mode m : supported) {
                        if (m == null) {
                            continue;
                        }
                        if (current != null
                                && (m.getPhysicalWidth() != current.getPhysicalWidth()
                                || m.getPhysicalHeight() != current.getPhysicalHeight())) {
                            continue;
                        }
                        float delta = Math.abs(m.getRefreshRate() - targetHz);
                        if (delta <= VerificationEngine.DEFAULT_HZ_TOLERANCE && delta < bestDelta) {
                            bestDelta = delta;
                            bestId = m.getModeId();
                        }
                    }
                    if (bestId > 0) {
                        params.preferredDisplayModeId = bestId;
                    }
                }
            } catch (Throwable ignored) {
                // Keep preferredRefreshRate even if display mode lookup fails.
            }
        }
        return true;
    }

    /**
     * API-30+ guarded wrapper for {@code Surface.setFrameRate(...)}. Safely returns {@code false}
     * on Android 9–10 (API 28–29) without throwing {@link NoSuchMethodError}.
     */
    public static boolean applySurfaceFrameRate(
            Surface surface,
            float frameRateHz,
            int compatibility,
            int changeStrategy) {
        return applySurfaceFrameRate(surface, frameRateHz, compatibility, changeStrategy, Build.VERSION.SDK_INT);
    }

    public static boolean applySurfaceFrameRate(
            Surface surface,
            float frameRateHz,
            int compatibility,
            int changeStrategy,
            int sdkInt) {
        if (surface == null || sdkInt < 30 || Float.isNaN(frameRateHz) || Float.isInfinite(frameRateHz)
                || frameRateHz < 0f) {
            return false;
        }
        try {
            if (sdkInt >= 31) {
                Method m3 = Surface.class.getMethod("setFrameRate", float.class, int.class, int.class);
                m3.invoke(surface, frameRateHz, compatibility, changeStrategy);
                return true;
            }
            Method m2 = Surface.class.getMethod("setFrameRate", float.class, int.class);
            m2.invoke(surface, frameRateHz, compatibility);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
