package com.hzlock.coloros.core.engine;

import com.hzlock.coloros.core.recovery.FileSnapshotStore;
import com.hzlock.coloros.core.recovery.RecoveryManager;
import com.hzlock.coloros.core.recovery.RecoveryReport;
import com.hzlock.coloros.core.recovery.RecoveryTrigger;
import com.hzlock.coloros.core.recovery.SnapshotManager;
import com.hzlock.coloros.core.recovery.SnapshotValue;
import com.hzlock.coloros.core.recovery.StateAccess;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class FallbackAndRecoveryTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    /**
     * In-memory fake OS state backing both StateReader and StateWriter, recording operation history.
     */
    private static final class FakeOsState implements StateAccess.StateReader, StateAccess.StateWriter {
        final Map<String, String> store = new LinkedHashMap<>();
        final List<String> ops = new ArrayList<>();

        String composite(String scope, String ns, String key) {
            return scope + "|" + ns + "|" + key;
        }

        void putDirectly(String scope, String ns, String key, String value) {
            store.put(composite(scope, ns, key), value);
        }

        void removeDirectly(String scope, String ns, String key) {
            store.remove(composite(scope, ns, key));
        }

        @Override
        public StateAccess.LiveState read(String scope, String namespace, String key) {
            String k = composite(scope, namespace, key);
            if (!store.containsKey(k)) {
                return StateAccess.LiveState.absent();
            }
            return StateAccess.LiveState.present(store.get(k));
        }

        @Override
        public StateAccess.WriteResult write(String scope, String namespace, String key, String value) {
            store.put(composite(scope, namespace, key), value);
            ops.add("WRITE:" + scope + "|" + namespace + "|" + key + "=" + value);
            return StateAccess.WriteResult.ok();
        }

        @Override
        public StateAccess.WriteResult delete(String scope, String namespace, String key) {
            store.remove(composite(scope, namespace, key));
            ops.add("DELETE:" + scope + "|" + namespace + "|" + key);
            return StateAccess.WriteResult.ok();
        }
    }

    private static DeviceCapabilities findN6Caps() {
        return DeviceCapabilities.builder()
                .manufacturer("OPPO")
                .brand("OPPO")
                .model("PLP120")
                .device("OP5D0BL1")
                .fingerprint("OPPO/PLP120/OP5D0BL1:17/CPH/17.0.1:user/release-keys")
                .apiLevel(37)
                .romFamily("coloros")
                .romVersion("17.0.1")
                .firmwareVersion("PLP120_17.0.1")
                .addService("oplusscreenmode", "com.oplus.screenmode.IOplusScreenMode")
                .addService("oplus_vrr_service", "com.oplus.vrr.IOplusVrrService")
                .addDisplayMode(new DeviceCapabilities.DisplayModeInfo(0, 1, 2248, 2480, 120.0f))
                .addDisplayMode(new DeviceCapabilities.DisplayModeInfo(0, 2, 2248, 2480, 60.0f))
                .supportsLtpo(true)
                .supportsVrr(true)
                .supportsArr(true)
                .vulkanVersion("1.3.0")
                .glesVersion("3.2")
                .addGrantedBackendId("normal_sdk")
                .addGrantedBackendId("write_settings")
                .addGrantedBackendId("shizuku")
                .build();
    }

    private abstract static class StubStrategy implements ExecutionStrategy {
        private final String id;
        private final String backend;
        private final VerificationStatus status;
        private final int cost;
        private final boolean rollback;
        private final StrategyRiskLevel risk;

        StubStrategy(
                String id,
                String backend,
                VerificationStatus status,
                int cost,
                boolean rollback,
                StrategyRiskLevel risk) {
            this.id = id;
            this.backend = backend;
            this.status = status;
            this.cost = cost;
            this.rollback = rollback;
            this.risk = risk;
        }

        @Override public String id() { return id; }
        @Override public String featureKey() { return "refresh_lock"; }
        @Override public String displayName() { return id; }
        @Override public String requiredBackendId() { return backend; }
        @Override public String requiredServiceName() { return null; }
        @Override public String requiredDescriptor() { return null; }
        @Override public int minApi() { return 28; }
        @Override public int maxApi() { return 99; }
        @Override public VerificationStatus verificationStatus() { return status; }
        @Override public int estimatedCostScore() { return cost; }
        @Override public boolean supportsRollback() { return rollback; }
        @Override public StrategyRiskLevel riskLevel() { return risk; }
        @Override public List<SnapshotTarget> snapshotTargets(ExecutionContext context) { return Collections.emptyList(); }
        @Override public StrategyApplyResult apply(ExecutionContext context) { return StrategyApplyResult.ok(id, "ok", 5L); }
        @Override public boolean rollback(ExecutionContext context) { return true; }
    }

    @Test
    public void testSevenStagePipelineRejectsUnverifiedNorm70AndRollsBackBeforeFallback() throws Exception {
        File snapFile = new File(tempFolder.newFolder(), "snapshots.json");
        FakeOsState os = new FakeOsState();
        os.putDirectly("global", "system", "peak_refresh_rate", "60.0");

        AtomicLong clockMs = new AtomicLong(1000L);
        SnapshotManager snapshotManager = new SnapshotManager(new FileSnapshotStore(snapFile), os, clockMs::get);
        RecoveryManager recoveryManager = new RecoveryManager(snapshotManager, os, os);

        List<String> eventLog = new ArrayList<>();

        // Primary strategy returns norm70_null:ok after mutating state, but display stays at 60Hz
        ExecutionStrategy primaryNorm70 = new StubStrategy(
                "oplus_norm70_null",
                "normal_sdk",
                VerificationStatus.VERIFIED,
                5,
                true,
                StrategyRiskLevel.LOW) {
            @Override
            public List<SnapshotTarget> snapshotTargets(ExecutionContext context) {
                return Collections.singletonList(
                        new SnapshotTarget("global", "system", "peak_refresh_rate", "120.0"));
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                eventLog.add("APPLY:primary");
                os.write("global", "system", "peak_refresh_rate", "120.0");
                // Simulates Oplus norm70_null:ok with exit-code-0 style ack
                return StrategyApplyResult.exitCodeZeroOnly("norm70_null:ok", 25L);
            }

            @Override
            public boolean rollback(ExecutionContext context) {
                eventLog.add("ROLLBACK_HOOK:primary");
                return true;
            }
        };

        // Fallback strategy verifies that primary's state was ALREADY rolled back to 60.0 before it runs
        ExecutionStrategy fallbackShizuku = new StubStrategy(
                "shizuku_verified_lock",
                "shizuku",
                VerificationStatus.PARTIAL,
                15,
                true,
                StrategyRiskLevel.LOW) {
            @Override
            public List<SnapshotTarget> snapshotTargets(ExecutionContext context) {
                return Collections.singletonList(
                        new SnapshotTarget("global", "system", "peak_refresh_rate", "120.0"));
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                // Verify primary rolled back BEFORE fallback starts!
                StateAccess.LiveState beforeFallback = os.read("global", "system", "peak_refresh_rate");
                eventLog.add("APPLY:fallback:saw=" + beforeFallback.getValue());
                os.write("global", "system", "peak_refresh_rate", "120.0");
                return StrategyApplyResult.ok("shizuku_sim", "120.0Hz", 40L);
            }
        };

        FallbackEngine engine = new FallbackEngine(
                snapshotManager,
                recoveryManager,
                new VerificationEngine(),
                FallbackEngine.Policy.builder()
                        .maxRetriesPerStrategy(0)
                        .initialBackoffMs(0L)
                        .build(),
                clockMs::get,
                FallbackEngine.NOOP_SLEEPER,
                FallbackEngine.DEFAULT_MONITOR);

        ExecutionContext ctx = ExecutionContext.builder("refresh_lock", findN6Caps())
                .snapshotManager(snapshotManager)
                .stateReader(os)
                .stateWriter(os)
                .build();

        // Verifier: for norm70_null returns physical display still at 60Hz (or tries to echo ok),
        // for shizuku_verified_lock confirms real physical 120.0Hz Display.Mode.
        VerificationEngine.StrategyVerifier verifier = (strategy, context, applyResult) -> {
            if ("oplus_norm70_null".equals(strategy.id())) {
                return VerificationEngine.rejectUnverifiedOplusNorm70(
                        applyResult.getRawPathTag(), 60.0, 120.0, 3.5);
            }
            return VerificationEngine.VerifyOutcome.verified("display_mode:120.0Hz", "Physical mode confirmed");
        };

        FallbackEngine.FallbackExecutionResult result = engine.execute(
                ctx,
                Arrays.asList(primaryNorm70, fallbackShizuku),
                verifier);

        assertTrue(result.isSucceeded());
        assertTrue(result.isDowngraded());
        assertEquals("shizuku_verified_lock", result.getActiveStrategyId());
        assertEquals("shizuku", result.getActiveBackendId());
        assertEquals("display_mode:120.0Hz", result.getActualState());
        assertFalse(result.isCircuitBroken());
        assertFalse(result.getDowngradeReasons().isEmpty());
        assertTrue(result.getDowngradeReasons().get(0).contains("norm70_null:ok"));

        // Confirm primary was rolled back to 60.0 BEFORE fallback applied!
        assertEquals(Arrays.asList("APPLY:primary", "ROLLBACK_HOOK:primary", "APPLY:fallback:saw=60.0"), eventLog);

        // Confirm all 7 stages appeared in trace
        List<FallbackEngine.Stage> stages = new ArrayList<>();
        for (FallbackEngine.TraceStep step : result.getTraceSteps()) {
            stages.add(step.getStage());
        }
        assertTrue(stages.contains(FallbackEngine.Stage.PROBE));
        assertTrue(stages.contains(FallbackEngine.Stage.PLAN));
        assertTrue(stages.contains(FallbackEngine.Stage.SNAPSHOT));
        assertTrue(stages.contains(FallbackEngine.Stage.APPLY));
        assertTrue(stages.contains(FallbackEngine.Stage.VERIFY));
        assertTrue(stages.contains(FallbackEngine.Stage.RESTORE));
        assertTrue(stages.contains(FallbackEngine.Stage.MONITOR));
    }

    @Test
    public void testVerificationEngineExplicitlyRejectsExitCodeZeroAndNorm70OkWithoutRealMeasurement() {
        VerificationEngine ve = new VerificationEngine();
        ExecutionStrategy norm70Strat = new StubStrategy(
                "norm70", "normal_sdk", VerificationStatus.VERIFIED, 5, true, StrategyRiskLevel.LOW) {
            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                return StrategyApplyResult.exitCodeZeroOnly("norm70_null:ok", 10L);
            }
        };
        ExecutionContext ctx = ExecutionContext.builder("refresh_lock", findN6Caps()).build();

        // Even if a buggy verifier claims verified=true with actualState="norm70_null:ok", guard MUST reject!
        VerificationEngine.VerifyOutcome norm70Rejected = ve.verify(
                norm70Strat,
                ctx,
                StrategyApplyResult.ok("norm70_null:ok", "norm70_null:ok", 10L),
                (s, c, a) -> VerificationEngine.VerifyOutcome.verified("norm70_null:ok", "binder ok"));
        assertFalse(norm70Rejected.isVerified());
        assertTrue(norm70Rejected.isRejectedWeakSignal());

        // Even if a buggy verifier claims verified=true with actualState="exit:0", guard MUST reject!
        VerificationEngine.VerifyOutcome exit0Rejected = ve.verify(
                norm70Strat,
                ctx,
                StrategyApplyResult.exitCodeZeroOnly("exit:0", 10L),
                (s, c, a) -> VerificationEngine.VerifyOutcome.verified("exit:0", "command returned 0"));
        assertFalse(exit0Rejected.isVerified());
        assertTrue(exit0Rejected.isRejectedWeakSignal());

        // Real physical Hz match passes!
        VerificationEngine.VerifyOutcome physicalPass = VerificationEngine.rejectUnverifiedOplusNorm70(
                "norm70_null:ok", 120.0, 120.0, 3.5);
        assertTrue(physicalPass.isVerified());
        assertEquals("display_mode:120.0Hz", physicalPass.getActualState());
    }

    @Test
    public void testBoundedRetriesExponentialBackoffFailureCacheCircuitBreakerAndAntiLoop() throws Exception {
        File snapFile = new File(tempFolder.newFolder(), "snapshots_cb.json");
        FakeOsState os = new FakeOsState();
        AtomicLong clockMs = new AtomicLong(10_000L);
        List<Long> recordedSleeps = new ArrayList<>();

        SnapshotManager snapshotManager = new SnapshotManager(new FileSnapshotStore(snapFile), os, clockMs::get);
        RecoveryManager recoveryManager = new RecoveryManager(snapshotManager, os, os);

        AtomicInteger s1Attempts = new AtomicInteger(0);
        AtomicInteger s2Attempts = new AtomicInteger(0);
        AtomicInteger s3Attempts = new AtomicInteger(0);

        ExecutionStrategy s1 = new StubStrategy("strat_1", "normal_sdk", VerificationStatus.VERIFIED, 5, true, StrategyRiskLevel.LOW) {
            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                s1Attempts.incrementAndGet();
                return StrategyApplyResult.failed("s1", "binder_dead", 10L);
            }
        };
        ExecutionStrategy s2 = new StubStrategy("strat_2", "normal_sdk", VerificationStatus.PARTIAL, 10, true, StrategyRiskLevel.LOW) {
            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                s2Attempts.incrementAndGet();
                throw new RuntimeException("simulated_exception");
            }
        };
        ExecutionStrategy s3 = new StubStrategy("strat_3", "normal_sdk", VerificationStatus.THEORETICAL, 20, true, StrategyRiskLevel.LOW) {
            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                s3Attempts.incrementAndGet();
                return StrategyApplyResult.ok("s3", "120Hz", 10L);
            }
        };

        FallbackEngine engine = new FallbackEngine(
                snapshotManager,
                recoveryManager,
                new VerificationEngine(),
                FallbackEngine.Policy.builder()
                        .maxRetriesPerStrategy(2)      // 1 initial + 2 retries = 3 attempts
                        .initialBackoffMs(100L)        // backoff: 100ms, 200ms
                        .maxBackoffMs(250L)
                        .failureCacheTtlMs(5_000L)
                        .circuitBreakerThreshold(2)    // trips after s1 & s2 fail; s3 never runs!
                        .circuitBreakerCooldownMs(10_000L)
                        .build(),
                clockMs::get,
                recordedSleeps::add,
                FallbackEngine.DEFAULT_MONITOR);

        ExecutionContext ctx = ExecutionContext.builder("refresh_lock", findN6Caps()).build();

        // Pass duplicate s1 intentionally to prove anti-loop prevents running s1 twice
        FallbackEngine.FallbackExecutionResult firstRun = engine.execute(
                ctx,
                Arrays.asList(s1, s1, s2, s3),
                (s, c, a) -> VerificationEngine.VerifyOutcome.verified("display_mode:120.0Hz", "ok"));

        assertFalse(firstRun.isSucceeded());
        assertTrue(firstRun.isCircuitBroken());
        assertEquals(3, s1Attempts.get()); // 1 + 2 retries, NOT 6 (anti-loop skipped duplicate s1!)
        assertEquals(3, s2Attempts.get());
        assertEquals(0, s3Attempts.get()); // Circuit breaker tripped before s3!
        assertEquals(Arrays.asList(100L, 200L, 100L, 200L), recordedSleeps);
        assertTrue(firstRun.getDowngradeReasons().contains("anti_loop_skip:strat_1"));
        assertTrue(engine.isCircuitOpen());
        assertTrue(engine.isFailureCached("refresh_lock", "strat_1"));

        // Immediate call while circuit breaker is open must short-circuit without calling any strategy
        FallbackEngine.FallbackExecutionResult blockedRun = engine.execute(
                ctx,
                Collections.singletonList(s3),
                (s, c, a) -> VerificationEngine.VerifyOutcome.verified("display_mode:120.0Hz", "ok"));
        assertFalse(blockedRun.isSucceeded());
        assertTrue(blockedRun.isCircuitBroken());
        assertEquals(0, s3Attempts.get());

        // Reset circuit breaker while failure cache is still hot (clock=11_000 < 15_000):
        // s1 and s2 MUST be skipped via failure cache and s3 succeeds!
        clockMs.set(11_000L);
        engine.resetCircuitBreaker();
        FallbackEngine.FallbackExecutionResult cachedSkipRun = engine.execute(
                ctx,
                Arrays.asList(s1, s2, s3),
                (s, c, a) -> VerificationEngine.VerifyOutcome.verified("display_mode:120.0Hz", "ok"));
        assertTrue(cachedSkipRun.isSucceeded());
        assertEquals("strat_3", cachedSkipRun.getActiveStrategyId());
        assertEquals(3, s1Attempts.get()); // Still 3 (skipped by cache)
        assertEquals(3, s2Attempts.get()); // Still 3 (skipped by cache)
        assertEquals(1, s3Attempts.get());

        // Advance clock past TTL -> failure cache expires
        clockMs.set(20_000L);
        assertFalse(engine.isFailureCached("refresh_lock", "strat_1"));
    }

    @Test
    public void testPerformanceBudgetOverrunTriggersStage7RestoreAndFallback() throws Exception {
        File snapFile = new File(tempFolder.newFolder(), "snapshots_perf.json");
        FakeOsState os = new FakeOsState();
        os.putDirectly("global", "system", "min_refresh_rate", "60.0");

        SnapshotManager sm = new SnapshotManager(new FileSnapshotStore(snapFile), os);
        RecoveryManager rm = new RecoveryManager(sm, os, os);

        ExecutionStrategy slowPrimary = new StubStrategy(
                "slow_primary", "normal_sdk", VerificationStatus.VERIFIED, 10, true, StrategyRiskLevel.LOW) {
            @Override
            public List<SnapshotTarget> snapshotTargets(ExecutionContext context) {
                return Collections.singletonList(new SnapshotTarget("global", "system", "min_refresh_rate", "120.0"));
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                os.write("global", "system", "min_refresh_rate", "120.0");
                // Exceeds 500ms budget
                return StrategyApplyResult.ok("slow", "120.0", 900L);
            }
        };

        ExecutionStrategy fastFallback = new StubStrategy(
                "fast_fallback", "normal_sdk", VerificationStatus.PARTIAL, 20, true, StrategyRiskLevel.LOW) {
            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                // Slow primary must have been restored to 60.0 first
                assertEquals("60.0", os.read("global", "system", "min_refresh_rate").getValue());
                return StrategyApplyResult.ok("fast", "120.0", 30L);
            }
        };

        FallbackEngine engine = new FallbackEngine(
                sm,
                rm,
                new VerificationEngine(),
                FallbackEngine.Policy.builder()
                        .maxRetriesPerStrategy(0)
                        .performanceBudgetMs(500L)
                        .build(),
                System::currentTimeMillis,
                FallbackEngine.NOOP_SLEEPER,
                FallbackEngine.DEFAULT_MONITOR);

        FallbackEngine.FallbackExecutionResult res = engine.execute(
                ExecutionContext.builder("refresh_lock", findN6Caps()).build(),
                Arrays.asList(slowPrimary, fastFallback),
                (s, c, a) -> VerificationEngine.VerifyOutcome.verified("display_mode:120.0Hz", "ok"));

        assertTrue(res.isSucceeded());
        assertTrue(res.isDowngraded());
        assertEquals("fast_fallback", res.getActiveStrategyId());
        assertTrue(res.getDowngradeReasons().get(0).contains("performance_budget_overrun"));
    }

    @Test
    public void testSnapshotAbsentKeyBaselinePreservationCrashReloadAndExternalModificationGuard() throws Exception {
        File snapFile = new File(tempFolder.newFolder(), "durable_snapshots.json");
        FakeOsState os = new FakeOsState();
        // Key A exists originally at "60.0"
        os.putDirectly("global", "system", "peak_refresh_rate", "60.0");
        // Key B is ABSENT originally!
        // Key C exists originally at "1" (will be externally modified later by user!)
        os.putDirectly("global", "secure", "settings_shutdown_adfr_oti", "1");

        AtomicLong clock = new AtomicLong(100L);
        FileSnapshotStore store = new FileSnapshotStore(snapFile);
        SnapshotManager sm1 = new SnapshotManager(store, os, clock::get);

        // 1. Capture Key A before first edit -> "90.0"
        sm1.captureBeforeWrite("global", "system", "peak_refresh_rate", "90.0");
        os.write("global", "system", "peak_refresh_rate", "90.0");

        // Mutate Key A a SECOND time in the same session -> "120.0"
        clock.set(200L);
        SnapshotValue secondCapture = sm1.captureBeforeWrite("global", "system", "peak_refresh_rate", "120.0");
        os.write("global", "system", "peak_refresh_rate", "120.0");

        // Original baseline MUST still be "60.0" (never overwritten with "90.0"!)
        assertTrue(secondCapture.existed());
        assertEquals("60.0", secondCapture.getOriginalValue());
        assertEquals("120.0", secondCapture.getExpectedAppliedValue());

        // 2. Capture ABSENT Key B before creating it with "1"
        clock.set(300L);
        SnapshotValue absentCapture = sm1.captureBeforeWrite("global", "system", "adfr_factory_mode", "1");
        assertTrue(absentCapture.isAbsent());
        assertNull(absentCapture.getOriginalValue());
        os.write("global", "system", "adfr_factory_mode", "1");

        // 3. Capture Key C ("1" -> "0"), then simulate EXTERNAL USER EDIT changing it to "2"
        clock.set(400L);
        sm1.captureBeforeWrite("global", "secure", "settings_shutdown_adfr_oti", "0");
        os.write("global", "secure", "settings_shutdown_adfr_oti", "0");
        // External edit by user or system settings UI:
        os.putDirectly("global", "secure", "settings_shutdown_adfr_oti", "2");

        // 4. SIMULATE PROCESS KILL & COLD START: discard sm1 completely, instantiate fresh sm2/rm2 from disk!
        SnapshotManager sm2 = new SnapshotManager(new FileSnapshotStore(snapFile), os, clock::get);
        assertEquals(3, sm2.size());
        assertEquals("60.0", sm2.getSnapshot("global", "system", "peak_refresh_rate").getOriginalValue());
        assertTrue(sm2.getSnapshot("global", "system", "adfr_factory_mode").isAbsent());

        List<String> warningLogs = new ArrayList<>();
        RecoveryManager rm2 = new RecoveryManager(sm2, os, os, (lvl, tag, msg) -> {
            if ("W".equals(lvl)) {
                warningLogs.add(msg);
            }
        });

        // Cold-start recovery (forceUserOverride = false)
        RecoveryReport report = rm2.recoverAfterColdStart(RecoveryTrigger.PROCESS_KILL_COLD_START);

        assertTrue(report.isFullyClean());
        assertEquals(2, report.getRestoredCount()); // Key A restored + Key B deleted
        assertEquals(1, report.getRestoredValueCount());
        assertEquals(1, report.getDeletedAbsentCount());
        assertEquals(1, report.getSkippedExternalEditCount());
        assertTrue(report.hasExternalConflicts());
        assertFalse(warningLogs.isEmpty());
        assertTrue(report.getDiagnosticSummary().contains("External modification conflict"));

        // Verify live OS state:
        // Key A restored to original baseline "60.0" (NOT "90.0"!)
        assertEquals("60.0", os.read("global", "system", "peak_refresh_rate").getValue());
        // Key B DELETED (back to ABSENT, not "null" or "0"!)
        assertTrue(os.read("global", "system", "adfr_factory_mode").isAbsent());
        // Key C UNTOUCHED at user's external edit "2"!
        assertEquals("2", os.read("global", "secure", "settings_shutdown_adfr_oti").getValue());

        // Now verify explicit Emergency Stop with forceUserOverride=true CAN force-restore Key C
        RecoveryReport forcedReport = rm2.emergencyStop(true);
        assertEquals(1, forcedReport.getRestoredValueCount());
        assertEquals("1", os.read("global", "secure", "settings_shutdown_adfr_oti").getValue());
        assertFalse(sm2.hasPendingSnapshots());
    }

    @Test
    public void testStrategyResolver13DimensionsAndZeroSilentEscalation() {
        DeviceCapabilities caps = findN6Caps(); // has normal_sdk, write_settings, shizuku — NO root!

        ExecutionStrategy verifiedOplus = new StubStrategy(
                "oplus_ps140", "normal_sdk", VerificationStatus.VERIFIED, 10, true, StrategyRiskLevel.LOW) {
            @Override public String requiredServiceName() { return "oplusscreenmode"; }
            @Override public String requiredDescriptor() { return "com.oplus.screenmode.IOplusScreenMode"; }
            @Override public java.util.Set<String> targetVendors() { return Collections.singleton("oppo"); }
            @Override public java.util.Set<String> targetRomFamilies() { return Collections.singleton("coloros"); }
            @Override public String targetFirmwareHint() { return "17.0.1"; }
            @Override public boolean requiresLtpo() { return true; }
        };

        ExecutionStrategy ungrantedRoot = new StubStrategy(
                "root_force", "root", VerificationStatus.VERIFIED, 5, true, StrategyRiskLevel.HIGH) {};

        ExecutionStrategy wrongDescriptor = new StubStrategy(
                "legacy_oppo", "normal_sdk", VerificationStatus.THEORETICAL, 10, true, StrategyRiskLevel.LOW) {
            @Override public String requiredServiceName() { return "oplusscreenmode"; }
            @Override public String requiredDescriptor() { return "com.oppo.screenmode.IOppoScreenMode"; }
        };

        ExecutionStrategy nonRollbackHighRisk = new StubStrategy(
                "unsafe_exp", "normal_sdk", VerificationStatus.UNTESTED, 50, false, StrategyRiskLevel.HIGH) {};

        StrategyResolver resolver = new StrategyResolver(id ->
                "oplus_ps140".equals(id)
                        ? new StrategyResolver.HistoryStats(10, 0)
                        : StrategyResolver.HistoryStats.EMPTY);

        StrategyResolver.ResolutionPlan plan = resolver.resolve(
                "refresh_lock",
                Arrays.asList(ungrantedRoot, wrongDescriptor, nonRollbackHighRisk, verifiedOplus),
                caps,
                RiskPreference.CONSERVATIVE);

        assertEquals(1, plan.getRankedCandidates().size());
        StrategyResolver.ScoredStrategy winner = plan.getRankedCandidates().get(0);
        assertEquals("oplus_ps140", winner.getStrategy().id());
        // Verify all 13 scoring dimensions are explicitly present
        assertEquals(13, winner.getDimensionScores().size());
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_DEVICE_CAPABILITY));
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_API_LEVEL));
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_VENDOR_ROM));
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_FIRMWARE));
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_SERVICE_EXISTENCE));
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_SERVICE_DESCRIPTOR));
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_REQUIRED_PERMISSION));
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_GRANTED_BACKEND));
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_HISTORICAL_SUCCESS));
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_VERIFICATION_STATUS));
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_ESTIMATED_COST));
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_ROLLBACK_CAPABILITY));
        assertNotNull(winner.getDimensionScores().get(StrategyResolver.DIM_RISK_PREFERENCE));

        // Confirm zero silent escalation: ungranted root was rejected
        assertEquals(3, plan.getRejectedStrategies().size());
        boolean sawRootRejected = false;
        boolean sawDescriptorRejected = false;
        for (StrategyResolver.RejectedStrategy r : plan.getRejectedStrategies()) {
            if ("root_force".equals(r.getStrategy().id())) {
                assertEquals(StrategyResolver.DIM_GRANTED_BACKEND, r.getDimension());
                sawRootRejected = true;
            }
            if ("legacy_oppo".equals(r.getStrategy().id())) {
                assertEquals(StrategyResolver.DIM_SERVICE_DESCRIPTOR, r.getDimension());
                sawDescriptorRejected = true;
            }
        }
        assertTrue(sawRootRejected);
        assertTrue(sawDescriptorRejected);
    }

    @Test
    public void testCapabilityEngineReadOnlyProbeDetectsColorOsAndCapabilities() {
        CapabilityEngine engine = new CapabilityEngine(new CapabilityEngine.SystemProbe() {
            @Override public String manufacturer() { return "OPPO"; }
            @Override public String brand() { return "OPPO"; }
            @Override public String model() { return "PLP120"; }
            @Override public String device() { return "OP5D0BL1"; }
            @Override public String fingerprint() { return "OPPO/PLP120:17/release-keys"; }
            @Override public int apiLevel() { return 37; }
            @Override public String firmwareDisplay() { return "PLP120_17.0.1"; }
            @Override public String getSystemProperty(String key) {
                return "ro.build.version.oplusrom.display.version".equals(key) ? "17.0.1" : "";
            }
            @Override public List<DeviceCapabilities.DisplayModeInfo> queryDisplayModes() {
                return Arrays.asList(
                        new DeviceCapabilities.DisplayModeInfo(0, 1, 2248, 2480, 120f),
                        new DeviceCapabilities.DisplayModeInfo(0, 2, 2248, 2480, 60f));
            }
            @Override public boolean queryArrSupport() { return true; }
            @Override public boolean queryVrrSupport(List<DeviceCapabilities.DisplayModeInfo> modes) { return true; }
            @Override public String queryVulkanVersion() { return "1.3.255"; }
            @Override public String queryGlesVersion() { return "3.2"; }
            @Override public String probeServiceDescriptorReadOnly(String serviceName) {
                if ("oplusscreenmode".equals(serviceName)) return "com.oplus.screenmode.IOplusScreenMode";
                if ("oplus_vrr_service".equals(serviceName)) return "com.oplus.vrr.IOplusVrrService";
                return null;
            }
        });

        DeviceCapabilities caps = engine.probe(Arrays.asList("normal_sdk", "shizuku"));
        assertEquals("coloros", caps.getRomFamily());
        assertEquals("17.0.1", caps.getRomVersion());
        assertTrue(caps.supportsArr());
        assertTrue(caps.supportsVrr());
        assertTrue(caps.supportsLtpo());
        assertEquals("com.oplus.screenmode.IOplusScreenMode", caps.getServiceDescriptor("oplusscreenmode"));
        assertTrue(caps.hasBackend("shizuku"));
        assertFalse(caps.hasBackend("root"));
    }
}
