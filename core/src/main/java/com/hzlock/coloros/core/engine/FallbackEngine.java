package com.hzlock.coloros.core.engine;

import com.hzlock.coloros.core.recovery.RecoveryManager;
import com.hzlock.coloros.core.recovery.RecoveryReport;
import com.hzlock.coloros.core.recovery.RecoveryTrigger;
import com.hzlock.coloros.core.recovery.SnapshotManager;
import com.hzlock.coloros.core.recovery.SnapshotValue;
import com.hzlock.coloros.core.recovery.StateAccess;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Deterministic 7-stage fallback orchestration engine:
 * Probe -> Plan -> Snapshot -> Apply -> Verify -> Monitor -> Restore.
 *
 * Guarantees:
 * - Zero silent privilege escalation (executes only already-granted backends).
 * - Finite per-strategy retries with bounded exponential backoff.
 * - TTL-based failure-path cache to avoid repeatedly hammering known-broken paths.
 * - Session circuit breaker tripping after N consecutive strategy failures.
 * - Anti-loop visited-strategy guard preventing cyclic re-entry.
 * - Mandatory rollback-before-fallback: on ANY apply exception, timeout, verification failure,
 *   weak-signal rejection (e.g. norm70_null:ok without real Hz confirmation), or performance
 *   budget overrun, captured snapshots are rolled back FIRST before attempting the next candidate.
 */
public final class FallbackEngine {

    public enum Stage {
        PROBE,
        PLAN,
        SNAPSHOT,
        APPLY,
        VERIFY,
        MONITOR,
        RESTORE
    }

    @FunctionalInterface
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    public static final Sleeper THREAD_SLEEPER = Thread::sleep;
    public static final Sleeper NOOP_SLEEPER = millis -> {};

    @FunctionalInterface
    public interface MonitorHook {
        MonitorOutcome onActivated(
                ExecutionStrategy strategy,
                ExecutionContext context,
                StrategyApplyResult applyResult,
                VerificationEngine.VerifyOutcome verifyOutcome);
    }

    public static final class MonitorOutcome {
        private final boolean healthy;
        private final String reason;

        private MonitorOutcome(boolean healthy, String reason) {
            this.healthy = healthy;
            this.reason = reason != null ? reason : "";
        }

        public static MonitorOutcome healthy(String reason) {
            return new MonitorOutcome(true, reason);
        }

        public static MonitorOutcome budgetOverrun(String reason) {
            return new MonitorOutcome(false, reason != null ? reason : "performance_budget_overrun");
        }

        public boolean isHealthy() {
            return healthy;
        }

        public String getReason() {
            return reason;
        }
    }

    public static final MonitorHook DEFAULT_MONITOR = (strategy, ctx, applyResult, verifyOutcome) ->
            MonitorOutcome.healthy("monitor_attached");

    public static final class Policy {
        private final int maxRetriesPerStrategy;
        private final long initialBackoffMs;
        private final long maxBackoffMs;
        private final long failureCacheTtlMs;
        private final int circuitBreakerThreshold;
        private final long circuitBreakerCooldownMs;
        private final long performanceBudgetMs;

        private Policy(Builder builder) {
            this.maxRetriesPerStrategy = Math.max(0, builder.maxRetriesPerStrategy);
            this.initialBackoffMs = Math.max(0L, builder.initialBackoffMs);
            this.maxBackoffMs = Math.max(this.initialBackoffMs, builder.maxBackoffMs);
            this.failureCacheTtlMs = Math.max(0L, builder.failureCacheTtlMs);
            this.circuitBreakerThreshold = Math.max(1, builder.circuitBreakerThreshold);
            this.circuitBreakerCooldownMs = Math.max(0L, builder.circuitBreakerCooldownMs);
            this.performanceBudgetMs = Math.max(1L, builder.performanceBudgetMs);
        }

        public static Builder builder() {
            return new Builder();
        }

        public static Policy defaults() {
            return builder().build();
        }

        public int getMaxRetriesPerStrategy() {
            return maxRetriesPerStrategy;
        }

        public long getInitialBackoffMs() {
            return initialBackoffMs;
        }

        public long getMaxBackoffMs() {
            return maxBackoffMs;
        }

        public long getFailureCacheTtlMs() {
            return failureCacheTtlMs;
        }

        public int getCircuitBreakerThreshold() {
            return circuitBreakerThreshold;
        }

        public long getCircuitBreakerCooldownMs() {
            return circuitBreakerCooldownMs;
        }

        public long getPerformanceBudgetMs() {
            return performanceBudgetMs;
        }

        public long computeBackoffMs(int retryIndex) {
            if (initialBackoffMs <= 0L || retryIndex <= 0) {
                return 0L;
            }
            int shift = Math.min(20, retryIndex - 1);
            long candidate = initialBackoffMs * (1L << shift);
            if (candidate < 0L || candidate > maxBackoffMs) {
                return maxBackoffMs;
            }
            return candidate;
        }

        public static final class Builder {
            private int maxRetriesPerStrategy = 1;
            private long initialBackoffMs = 150L;
            private long maxBackoffMs = 2_000L;
            private long failureCacheTtlMs = 60_000L;
            private int circuitBreakerThreshold = 5;
            private long circuitBreakerCooldownMs = 30_000L;
            private long performanceBudgetMs = 2_500L;

            public Builder maxRetriesPerStrategy(int maxRetriesPerStrategy) {
                this.maxRetriesPerStrategy = maxRetriesPerStrategy;
                return this;
            }

            public Builder initialBackoffMs(long initialBackoffMs) {
                this.initialBackoffMs = initialBackoffMs;
                return this;
            }

            public Builder maxBackoffMs(long maxBackoffMs) {
                this.maxBackoffMs = maxBackoffMs;
                return this;
            }

            public Builder failureCacheTtlMs(long failureCacheTtlMs) {
                this.failureCacheTtlMs = failureCacheTtlMs;
                return this;
            }

            public Builder circuitBreakerThreshold(int circuitBreakerThreshold) {
                this.circuitBreakerThreshold = circuitBreakerThreshold;
                return this;
            }

            public Builder circuitBreakerCooldownMs(long circuitBreakerCooldownMs) {
                this.circuitBreakerCooldownMs = circuitBreakerCooldownMs;
                return this;
            }

            public Builder performanceBudgetMs(long performanceBudgetMs) {
                this.performanceBudgetMs = performanceBudgetMs;
                return this;
            }

            public Policy build() {
                return new Policy(this);
            }
        }
    }

    public static final class TraceStep {
        private final Stage stage;
        private final String strategyId;
        private final int attempt;
        private final String detail;
        private final long timestampMs;

        public TraceStep(Stage stage, String strategyId, int attempt, String detail, long timestampMs) {
            this.stage = Objects.requireNonNull(stage, "stage");
            this.strategyId = strategyId != null ? strategyId : "";
            this.attempt = attempt;
            this.detail = detail != null ? detail : "";
            this.timestampMs = timestampMs;
        }

        public Stage getStage() {
            return stage;
        }

        public String getStrategyId() {
            return strategyId;
        }

        public int getAttempt() {
            return attempt;
        }

        public String getDetail() {
            return detail;
        }

        public long getTimestampMs() {
            return timestampMs;
        }

        @Override
        public String toString() {
            return "[" + stage + "]"
                    + (strategyId.isEmpty() ? "" : "(" + strategyId + "#" + attempt + ")")
                    + " " + detail;
        }
    }

    public static final class FallbackExecutionResult {
        private final boolean succeeded;
        private final String activeStrategyId;
        private final String activeBackendId;
        private final String actualState;
        private final boolean downgraded;
        private final List<String> downgradeReasons;
        private final List<TraceStep> traceSteps;
        private final boolean circuitBroken;
        private final RecoveryReport lastRecoveryReport;

        public FallbackExecutionResult(
                boolean succeeded,
                String activeStrategyId,
                String activeBackendId,
                String actualState,
                boolean downgraded,
                List<String> downgradeReasons,
                List<TraceStep> traceSteps,
                boolean circuitBroken,
                RecoveryReport lastRecoveryReport) {
            this.succeeded = succeeded;
            this.activeStrategyId = activeStrategyId;
            this.activeBackendId = activeBackendId;
            this.actualState = actualState != null ? actualState : "";
            this.downgraded = downgraded;
            this.downgradeReasons = Collections.unmodifiableList(new ArrayList<>(downgradeReasons));
            this.traceSteps = Collections.unmodifiableList(new ArrayList<>(traceSteps));
            this.circuitBroken = circuitBroken;
            this.lastRecoveryReport = lastRecoveryReport;
        }

        public boolean isSucceeded() {
            return succeeded;
        }

        public String getActiveStrategyId() {
            return activeStrategyId;
        }

        public String getActiveBackendId() {
            return activeBackendId;
        }

        public String getActualState() {
            return actualState;
        }

        public boolean isDowngraded() {
            return downgraded;
        }

        public List<String> getDowngradeReasons() {
            return downgradeReasons;
        }

        public List<TraceStep> getTraceSteps() {
            return traceSteps;
        }

        public boolean isCircuitBroken() {
            return circuitBroken;
        }

        public RecoveryReport getLastRecoveryReport() {
            return lastRecoveryReport;
        }
    }

    private static final class CachedFailure {
        final long expiresAtMs;
        final String reason;

        CachedFailure(long expiresAtMs, String reason) {
            this.expiresAtMs = expiresAtMs;
            this.reason = reason;
        }
    }

    private static final class MutableHistory implements StrategyResolver.StrategyHistoryProvider {
        private final Map<String, int[]> counts = new LinkedHashMap<>();

        synchronized void recordSuccess(String strategyId) {
            int[] pair = counts.computeIfAbsent(strategyId, k -> new int[2]);
            pair[0]++;
        }

        synchronized void recordFailure(String strategyId) {
            int[] pair = counts.computeIfAbsent(strategyId, k -> new int[2]);
            pair[1]++;
        }

        @Override
        public synchronized StrategyResolver.HistoryStats getHistory(String strategyId) {
            int[] pair = counts.get(strategyId);
            if (pair == null) {
                return StrategyResolver.HistoryStats.EMPTY;
            }
            return new StrategyResolver.HistoryStats(pair[0], pair[1]);
        }
    }

    private final StrategyResolver resolver;
    private final SnapshotManager snapshotManager;
    private final RecoveryManager recoveryManager;
    private final VerificationEngine verificationEngine;
    private final Policy policy;
    private final StateAccess.Clock clock;
    private final Sleeper sleeper;
    private final MonitorHook monitorHook;
    private final MutableHistory sessionHistory;
    private final Map<String, CachedFailure> failureCache = new LinkedHashMap<>();

    private int consecutiveFailures = 0;
    private long circuitOpenUntilMs = 0L;

    public FallbackEngine(
            SnapshotManager snapshotManager,
            RecoveryManager recoveryManager,
            VerificationEngine verificationEngine,
            Policy policy,
            StateAccess.Clock clock,
            Sleeper sleeper,
            MonitorHook monitorHook) {
        this.sessionHistory = new MutableHistory();
        this.resolver = new StrategyResolver(this.sessionHistory);
        this.snapshotManager = Objects.requireNonNull(snapshotManager, "snapshotManager");
        this.recoveryManager = Objects.requireNonNull(recoveryManager, "recoveryManager");
        this.verificationEngine = Objects.requireNonNull(verificationEngine, "verificationEngine");
        this.policy = policy != null ? policy : Policy.defaults();
        this.clock = clock != null ? clock : System::currentTimeMillis;
        this.sleeper = sleeper != null ? sleeper : THREAD_SLEEPER;
        this.monitorHook = monitorHook != null ? monitorHook : DEFAULT_MONITOR;
    }

    public FallbackEngine(
            StrategyResolver customResolver,
            SnapshotManager snapshotManager,
            RecoveryManager recoveryManager,
            VerificationEngine verificationEngine,
            Policy policy,
            StateAccess.Clock clock,
            Sleeper sleeper,
            MonitorHook monitorHook) {
        this.sessionHistory = new MutableHistory();
        this.resolver = Objects.requireNonNull(customResolver, "customResolver");
        this.snapshotManager = Objects.requireNonNull(snapshotManager, "snapshotManager");
        this.recoveryManager = Objects.requireNonNull(recoveryManager, "recoveryManager");
        this.verificationEngine = Objects.requireNonNull(verificationEngine, "verificationEngine");
        this.policy = policy != null ? policy : Policy.defaults();
        this.clock = clock != null ? clock : System::currentTimeMillis;
        this.sleeper = sleeper != null ? sleeper : THREAD_SLEEPER;
        this.monitorHook = monitorHook != null ? monitorHook : DEFAULT_MONITOR;
    }

    public synchronized boolean isCircuitOpen() {
        long now = clock.nowMs();
        if (circuitOpenUntilMs > 0L && now < circuitOpenUntilMs) {
            return true;
        }
        if (circuitOpenUntilMs > 0L && now >= circuitOpenUntilMs) {
            // Cooldown expired: allow half-open retry
            circuitOpenUntilMs = 0L;
            consecutiveFailures = 0;
        }
        return false;
    }

    public synchronized void resetCircuitBreaker() {
        consecutiveFailures = 0;
        circuitOpenUntilMs = 0L;
    }

    public synchronized void clearFailureCache() {
        failureCache.clear();
    }

    public synchronized boolean isFailureCached(String featureKey, String strategyId) {
        String key = failureCacheKey(featureKey, strategyId);
        CachedFailure entry = failureCache.get(key);
        if (entry == null) {
            return false;
        }
        if (clock.nowMs() >= entry.expiresAtMs) {
            failureCache.remove(key);
            return false;
        }
        return true;
    }

    /**
     * Executes the strict 7-stage fallback pipeline for a feature using an already-probed
     * {@link ExecutionContext} (which contains the {@link DeviceCapabilities} snapshot).
     */
    public synchronized FallbackExecutionResult execute(
            ExecutionContext context,
            List<ExecutionStrategy> candidates,
            VerificationEngine.StrategyVerifier verifier) {
        Objects.requireNonNull(context, "context");
        List<TraceStep> trace = new ArrayList<>();
        List<String> downgradeReasons = new ArrayList<>();
        RecoveryReport lastRecoveryReport = null;

        DeviceCapabilities caps = context.getCapabilities();
        String featureKey = context.getFeatureKey();

        // STAGE 1: PROBE
        trace.add(new TraceStep(
                Stage.PROBE,
                "",
                0,
                "device=" + caps.getManufacturer() + "/" + caps.getModel()
                        + " api=" + caps.getApiLevel()
                        + " rom=" + caps.getRomFamily()
                        + " grantedBackends=" + caps.getGrantedBackendIds(),
                clock.nowMs()));

        if (isCircuitOpen()) {
            String reason = "circuit_breaker_open:consecutiveFailures=" + consecutiveFailures;
            downgradeReasons.add(reason);
            trace.add(new TraceStep(Stage.PLAN, "", 0, reason, clock.nowMs()));
            return new FallbackExecutionResult(
                    false,
                    null,
                    null,
                    "circuit_broken",
                    false,
                    downgradeReasons,
                    trace,
                    true,
                    null);
        }

        // STAGE 2: PLAN
        StrategyResolver.ResolutionPlan plan = resolver.resolve(
                featureKey,
                candidates,
                caps,
                context.getRiskPreference());

        for (StrategyResolver.RejectedStrategy rejected : plan.getRejectedStrategies()) {
            trace.add(new TraceStep(
                    Stage.PLAN,
                    rejected.getStrategy().id(),
                    0,
                    "rejected:" + rejected.getDimension() + ":" + rejected.getReason(),
                    clock.nowMs()));
        }

        if (!plan.hasCandidates()) {
            String reason = "no_eligible_strategies";
            downgradeReasons.add(reason);
            trace.add(new TraceStep(Stage.PLAN, "", 0, reason, clock.nowMs()));
            return new FallbackExecutionResult(
                    false,
                    null,
                    null,
                    "no_eligible_strategies",
                    false,
                    downgradeReasons,
                    trace,
                    false,
                    null);
        }

        String primaryPlannedId = plan.getRankedCandidates().get(0).getStrategy().id();
        trace.add(new TraceStep(
                Stage.PLAN,
                primaryPlannedId,
                0,
                "rankedCount=" + plan.getRankedCandidates().size() + " primary=" + primaryPlannedId,
                clock.nowMs()));

        // Anti-loop visited set prevents cyclic or duplicate strategy re-entry in a single execution
        Set<String> visitedStrategyIds = new LinkedHashSet<>();

        for (StrategyResolver.ScoredStrategy scored : plan.getRankedCandidates()) {
            ExecutionStrategy strategy = scored.getStrategy();
            String strategyId = strategy.id();

            if (!visitedStrategyIds.add(strategyId)) {
                String loopReason = "anti_loop_skip:" + strategyId;
                downgradeReasons.add(loopReason);
                trace.add(new TraceStep(Stage.PLAN, strategyId, 0, loopReason, clock.nowMs()));
                continue;
            }

            if (isFailureCached(featureKey, strategyId)) {
                CachedFailure cached = failureCache.get(failureCacheKey(featureKey, strategyId));
                String cacheReason = "failure_cache_skip:" + strategyId
                        + (cached != null ? "(" + cached.reason + ")" : "");
                downgradeReasons.add(cacheReason);
                trace.add(new TraceStep(Stage.PLAN, strategyId, 0, cacheReason, clock.nowMs()));
                continue;
            }

            int maxAttempts = 1 + policy.getMaxRetriesPerStrategy();
            String lastFailureReason = "";

            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                if (attempt > 1) {
                    long backoffMs = policy.computeBackoffMs(attempt - 1);
                    trace.add(new TraceStep(
                            Stage.PLAN,
                            strategyId,
                            attempt,
                            "retry_backoff_ms=" + backoffMs,
                            clock.nowMs()));
                    if (backoffMs > 0L) {
                        try {
                            sleeper.sleep(backoffMs);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            lastFailureReason = "interrupted_during_backoff";
                            downgradeReasons.add(strategyId + ":" + lastFailureReason);
                            return new FallbackExecutionResult(
                                    false,
                                    null,
                                    null,
                                    "interrupted",
                                    false,
                                    downgradeReasons,
                                    trace,
                                    false,
                                    lastRecoveryReport);
                        }
                    }
                }

                // STAGE 3: SNAPSHOT
                List<SnapshotValue> capturedForAttempt = new ArrayList<>();
                try {
                    List<SnapshotTarget> targets = strategy.snapshotTargets(context);
                    if (targets != null) {
                        for (SnapshotTarget target : targets) {
                            SnapshotValue snap = snapshotManager.captureBeforeWrite(
                                    target.getScope(),
                                    target.getNamespace(),
                                    target.getKey(),
                                    target.getExpectedAppliedValue());
                            capturedForAttempt.add(snap);
                        }
                    }
                    trace.add(new TraceStep(
                            Stage.SNAPSHOT,
                            strategyId,
                            attempt,
                            "captured=" + capturedForAttempt.size(),
                            clock.nowMs()));
                } catch (IOException snapshotErr) {
                    lastFailureReason = "snapshot_failed:" + snapshotErr.getMessage();
                    trace.add(new TraceStep(Stage.SNAPSHOT, strategyId, attempt, lastFailureReason, clock.nowMs()));
                    // Cannot mutate safely without snapshot — skip directly to next strategy
                    break;
                }

                // STAGE 4: APPLY
                StrategyApplyResult applyResult;
                long applyStart = clock.nowMs();
                try {
                    applyResult = strategy.apply(context);
                    if (applyResult == null) {
                        applyResult = StrategyApplyResult.failed(
                                strategyId,
                                "null_apply_result",
                                Math.max(0L, clock.nowMs() - applyStart));
                    }
                    trace.add(new TraceStep(
                            Stage.APPLY,
                            strategyId,
                            attempt,
                            "invoked=" + applyResult.isInvoked()
                                    + " tag=" + applyResult.getRawPathTag()
                                    + " elapsedMs=" + applyResult.getElapsedMs(),
                            clock.nowMs()));
                } catch (Exception applyEx) {
                    long elapsed = Math.max(0L, clock.nowMs() - applyStart);
                    applyResult = StrategyApplyResult.failed(
                            strategyId,
                            applyEx.getClass().getSimpleName() + ":" + applyEx.getMessage(),
                            elapsed);
                    trace.add(new TraceStep(
                            Stage.APPLY,
                            strategyId,
                            attempt,
                            "exception:" + applyResult.getErrorMessage(),
                            clock.nowMs()));
                }

                // Check performance budget overrun & timeout on apply
                String failureReason = null;
                VerificationEngine.VerifyOutcome verifyOutcome = null;

                if (!applyResult.isInvoked()) {
                    failureReason = applyResult.isTimedOut()
                            ? "apply_timeout"
                            : ("apply_failed:" + applyResult.getErrorMessage());
                } else if (applyResult.getElapsedMs() > policy.getPerformanceBudgetMs()
                        || applyResult.getElapsedMs() > context.getTimeoutMs()) {
                    failureReason = "performance_budget_overrun:elapsedMs=" + applyResult.getElapsedMs()
                            + ",budgetMs=" + Math.min(policy.getPerformanceBudgetMs(), context.getTimeoutMs());
                } else {
                    // STAGE 5: VERIFY
                    verifyOutcome = verificationEngine.verify(strategy, context, applyResult, verifier);
                    trace.add(new TraceStep(
                            Stage.VERIFY,
                            strategyId,
                            attempt,
                            "verified=" + verifyOutcome.isVerified()
                                    + " actual=" + verifyOutcome.getActualState()
                                    + " reason=" + verifyOutcome.getReason(),
                            clock.nowMs()));
                    if (!verifyOutcome.isVerified()) {
                        failureReason = "verify_failed:" + verifyOutcome.getReason();
                    }
                }

                // STAGE 6: MONITOR (only if Apply + Verify succeeded)
                if (failureReason == null) {
                    MonitorOutcome monitorOutcome = monitorHook.onActivated(
                            strategy,
                            context,
                            applyResult,
                            verifyOutcome);
                    if (monitorOutcome == null) {
                        monitorOutcome = MonitorOutcome.healthy("default");
                    }
                    trace.add(new TraceStep(
                            Stage.MONITOR,
                            strategyId,
                            attempt,
                            "healthy=" + monitorOutcome.isHealthy() + " reason=" + monitorOutcome.getReason(),
                            clock.nowMs()));
                    if (!monitorOutcome.isHealthy()) {
                        failureReason = "monitor_rejected:" + monitorOutcome.getReason();
                    }
                }

                if (failureReason == null) {
                    // Full pipeline succeeded!
                    consecutiveFailures = 0;
                    circuitOpenUntilMs = 0L;
                    sessionHistory.recordSuccess(strategyId);
                    boolean downgraded = !strategyId.equals(primaryPlannedId);
                    return new FallbackExecutionResult(
                            true,
                            strategyId,
                            strategy.requiredBackendId(),
                            verifyOutcome.getActualState(),
                            downgraded,
                            downgradeReasons,
                            trace,
                            false,
                            lastRecoveryReport);
                }

                // STAGE 7: RESTORE (mandatory rollback BEFORE retrying or trying next candidate!)
                lastFailureReason = failureReason;
                lastRecoveryReport = rollbackAttempt(strategy, context, capturedForAttempt, attempt, failureReason, trace);
            }

            // Exhausted retries for this strategy -> cache failure, update history & circuit breaker
            String downgradeEntry = strategyId + ":" + lastFailureReason;
            downgradeReasons.add(downgradeEntry);
            sessionHistory.recordFailure(strategyId);
            if (policy.getFailureCacheTtlMs() > 0L) {
                failureCache.put(
                        failureCacheKey(featureKey, strategyId),
                        new CachedFailure(clock.nowMs() + policy.getFailureCacheTtlMs(), lastFailureReason));
            }
            consecutiveFailures++;
            if (consecutiveFailures >= policy.getCircuitBreakerThreshold()) {
                circuitOpenUntilMs = clock.nowMs() + policy.getCircuitBreakerCooldownMs();
                String cbReason = "circuit_breaker_tripped:threshold=" + policy.getCircuitBreakerThreshold();
                downgradeReasons.add(cbReason);
                trace.add(new TraceStep(Stage.RESTORE, strategyId, 0, cbReason, clock.nowMs()));
                return new FallbackExecutionResult(
                        false,
                        null,
                        null,
                        "circuit_broken",
                        false,
                        downgradeReasons,
                        trace,
                        true,
                        lastRecoveryReport);
            }
        }

        return new FallbackExecutionResult(
                false,
                null,
                null,
                "all_strategies_failed",
                false,
                downgradeReasons,
                trace,
                false,
                lastRecoveryReport);
    }

    private RecoveryReport rollbackAttempt(
            ExecutionStrategy strategy,
            ExecutionContext context,
            List<SnapshotValue> capturedForAttempt,
            int attempt,
            String triggerReason,
            List<TraceStep> trace) {
        StringBuilder rollbackDetail = new StringBuilder("trigger=").append(triggerReason);
        if (strategy.supportsRollback()) {
            try {
                boolean hookOk = strategy.rollback(context);
                rollbackDetail.append(" strategyRollback=").append(hookOk);
            } catch (Exception rbEx) {
                rollbackDetail.append(" strategyRollbackErr=").append(rbEx.getMessage());
            }
        }
        RecoveryReport report = recoveryManager.restoreKeys(
                capturedForAttempt,
                RecoveryTrigger.STRATEGY_FAILURE,
                false);
        rollbackDetail.append(" restored=").append(report.getRestoredCount())
                .append(" skipped=").append(report.getSkippedCount())
                .append(" failed=").append(report.getFailedCount());
        trace.add(new TraceStep(
                Stage.RESTORE,
                strategy.id(),
                attempt,
                rollbackDetail.toString(),
                clock.nowMs()));
        return report;
    }

    private static String failureCacheKey(String featureKey, String strategyId) {
        return (featureKey == null ? "" : featureKey) + "|" + (strategyId == null ? "" : strategyId);
    }
}
