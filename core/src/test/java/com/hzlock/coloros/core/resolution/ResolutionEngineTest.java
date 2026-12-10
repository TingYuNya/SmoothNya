package com.hzlock.coloros.core.resolution;

import android.content.Context;

import com.hzlock.coloros.core.permission.BackendCapability;
import com.hzlock.coloros.core.permission.BackendId;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.permission.BackendReport;
import com.hzlock.coloros.core.permission.BackendState;
import com.hzlock.coloros.core.permission.ExecResult;
import com.hzlock.coloros.core.permission.NormalSdkBackend;
import com.hzlock.coloros.core.permission.PermissionBackend;
import com.hzlock.coloros.core.permission.ReadOnlyBackend;
import com.hzlock.coloros.core.permission.SettingNamespace;
import com.hzlock.coloros.core.recovery.FileSnapshotStore;
import com.hzlock.coloros.core.recovery.RecoveryManager;
import com.hzlock.coloros.core.recovery.RecoveryReport;
import com.hzlock.coloros.core.recovery.RecoveryTrigger;
import com.hzlock.coloros.core.recovery.SnapshotManager;
import com.hzlock.coloros.core.recovery.StateAccess;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Unit tests for Milestone 5: 7-Tier Minimal-Blast-Radius ResolutionEngine, Android 13 vs 14+
 * cmd game set grammar, aspect-ratio &amp; density safety bounds, and WmConfirmSession 15-second
 * confirmation / automatic rollback state machine.
 */
public class ResolutionEngineTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private static final class FakeWmHarness implements StateAccess.StateReader {
        final Map<String, String> wmState = new LinkedHashMap<>();
        final List<String> shellCommands = new ArrayList<>();

        String key(String scope, String ns, String k) {
            return scope + "|" + ns + "|" + k;
        }

        @Override
        public StateAccess.LiveState read(String scope, String namespace, String k) {
            String full = key(scope, namespace, k);
            if (!wmState.containsKey(full)) {
                return StateAccess.LiveState.absent();
            }
            return StateAccess.LiveState.present(wmState.get(full));
        }

        PermissionBackend shizukuBackend(boolean connected) {
            Set<BackendCapability> caps = EnumSet.of(
                    BackendCapability.SHELL_EXEC,
                    BackendCapability.GAME_MODE_CMD,
                    BackendCapability.WM_DISPLAY_CONTROL,
                    BackendCapability.READ_SETTINGS,
                    BackendCapability.WRITE_SYSTEM_SETTINGS,
                    BackendCapability.WRITE_SECURE_SETTINGS);
            return new PermissionBackend() {
                @Override public BackendId getId() { return BackendId.SHIZUKU; }
                @Override public String getDisplayName() { return "FakeShizuku"; }
                @Override public String getPurposeDisclosure() { return "test"; }
                @Override public int getDefaultPriority() { return BackendId.SHIZUKU.getDefaultPriority(); }
                @Override public BackendState probe(Context context) {
                    return connected ? BackendState.CONNECTED : BackendState.PERMISSION_DENIED;
                }
                @Override public BackendState initialize(Context context) { return probe(context); }
                @Override public boolean isConnected() { return connected; }
                @Override public BackendState getState() {
                    return connected ? BackendState.CONNECTED : BackendState.PERMISSION_DENIED;
                }
                @Override public Set<BackendCapability> getCapabilities() { return caps; }
                @Override public ExecResult readSetting(Context context, SettingNamespace namespace, String k) {
                    return ExecResult.settingAbsent(BackendId.SHIZUKU, 1L);
                }
                @Override public ExecResult writeSetting(Context context, SettingNamespace namespace, String k, String v) {
                    return ExecResult.success(BackendId.SHIZUKU, v, 1L);
                }
                @Override public ExecResult deleteSetting(Context context, SettingNamespace namespace, String k) {
                    return ExecResult.success(BackendId.SHIZUKU, "1", 1L);
                }
                @Override
                public ExecResult executeShell(String command, long timeoutMs) {
                    shellCommands.add(command);
                    applySimulatedWmEffect(command);
                    return ExecResult.success(BackendId.SHIZUKU, "ok", 2L);
                }
                @Override public ExecResult transactBinder(String s, String d, int c, byte[] p, long t) {
                    return ExecResult.binderSuccess(BackendId.SHIZUKU, new byte[0], 1L);
                }
                @Override public void release() {}
                @Override public String getLastError() { return null; }
                @Override
                public BackendReport buildReport() {
                    return new BackendReport(
                            BackendId.SHIZUKU, "FakeShizuku", getState(),
                            BackendId.SHIZUKU.getDefaultPriority(), connected, true,
                            caps, "test", null, 0L, false);
                }
            };
        }

        private void applySimulatedWmEffect(String cmd) {
            if (cmd == null) return;
            int displayId = 0;
            String trimmed = cmd.trim();
            int dIdx = trimmed.indexOf(" -d ");
            if (dIdx > 0) {
                try {
                    displayId = Integer.parseInt(trimmed.substring(dIdx + 4).trim());
                } catch (NumberFormatException ignored) {
                    displayId = 0;
                }
                trimmed = trimmed.substring(0, dIdx).trim();
            }
            String scope = "resolution:display:" + displayId;
            if (trimmed.equals("wm size reset")) {
                wmState.remove(key(scope, "wm", "size"));
            } else if (trimmed.startsWith("wm size ")) {
                wmState.put(key(scope, "wm", "size"), trimmed.substring("wm size ".length()).trim());
            } else if (trimmed.equals("wm density reset")) {
                wmState.remove(key(scope, "wm", "density"));
            } else if (trimmed.startsWith("wm density ")) {
                wmState.put(key(scope, "wm", "density"), trimmed.substring("wm density ".length()).trim());
            }
        }
    }

    private ResolutionEngine buildEngine(FakeWmHarness harness, boolean shizukuConnected, AtomicLong clockMs)
            throws Exception {
        BackendManager bm = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                harness.shizukuBackend(shizukuConnected),
                new ReadOnlyBackend()));
        File snapFile = new File(tempFolder.newFolder(), "resolution_snapshots.json");
        StateAccess.Clock clock = clockMs::get;
        SnapshotManager snapshotManager = new SnapshotManager(new FileSnapshotStore(snapFile), harness, clock);
        StateAccess.StateWriter wmWriter = ResolutionEngine.createWmRecoveryStateWriter(bm);
        RecoveryManager recoveryManager = new RecoveryManager(snapshotManager, harness, wmWriter);
        ResolutionEngine engine = new ResolutionEngine(bm, snapshotManager, recoveryManager, clock);
        engine.registerDisplayBaseline(new ResolutionEngine.DisplayBaseline(0, 1440, 3168, 560));
        return engine;
    }

    // -------------------------------------------------------------------------
    // 1. 7-Tier Minimal-Blast-Radius Priority
    // -------------------------------------------------------------------------

    @Test
    public void sevenTierPriorityPrefersPerAppGameModeOverGlobalWmSize() throws Exception {
        assertEquals(7, ResolutionTier.values().length);
        assertTrue(ResolutionTier.APP_PUBLIC_CONFIG.getBlastRadiusRank()
                < ResolutionTier.ANDROID_GAME_MODE_DOWNSCALE.getBlastRadiusRank());
        assertTrue(ResolutionTier.ANDROID_GAME_MODE_DOWNSCALE.getBlastRadiusRank()
                < ResolutionTier.GLOBAL_WM_LOGICAL_SIZE.getBlastRadiusRank());

        FakeWmHarness harness = new FakeWmHarness();
        ResolutionEngine engine = buildEngine(harness, true, new AtomicLong(1_000L));

        ResolutionRequest gameReq = ResolutionRequest.builder()
                .displayId(0)
                .packageName("com.example.game")
                .scaleRatio(0.70f)
                .allowGlobalWmFallback(true)
                .appIsGameCategory(true)
                .build();

        ResolutionEngine.ResolutionApplyResult result = engine.apply(gameReq, 34);
        assertTrue(result.isSucceeded());
        assertEquals(ResolutionTier.ANDROID_GAME_MODE_DOWNSCALE, result.getPlan().getSelectedTier());
        assertFalse(result.getPlan().isLogicalOnly());
        assertFalse(result.getPlan().requiresConfirmationCountdown());
        assertNull(result.getConfirmSession());
        assertEquals("cmd game set --mode 2 --downscale 0.7 com.example.game", result.getExecutedCommand());
        assertEquals(1, harness.shellCommands.size());
        assertFalse(harness.shellCommands.get(0).startsWith("wm "));

        // Registering Tier 1 APP_PUBLIC_CONFIG handler takes precedence over Tier 3 Game Mode
        engine.registerTierHandler(ResolutionTier.APP_PUBLIC_CONFIG, new ResolutionEngine.TierHandler() {
            @Override public boolean supports(ResolutionRequest request, int sdkInt) { return true; }
            @Override public ExecResult apply(ResolutionRequest request, ResolutionPlan plan) {
                return ExecResult.success(BackendId.NORMAL_SDK, "app_config_applied", 1L);
            }
            @Override public ExecResult reset(ResolutionRequest request) {
                return ExecResult.success(BackendId.NORMAL_SDK, "app_config_reset", 1L);
            }
        });
        ResolutionPlan tier1Plan = engine.plan(gameReq, 34);
        assertEquals(ResolutionTier.APP_PUBLIC_CONFIG, tier1Plan.getSelectedTier());
    }

    // -------------------------------------------------------------------------
    // 2. Android 13 vs Android 14+ cmd game set Exact Syntax & Discrete Clamping
    // -------------------------------------------------------------------------

    @Test
    public void cmdGameSetSyntaxHonorsAndroid13WordModeVsAndroid14PlusIntegerMode() {
        // Android 13 (API 33): mandatory word mode
        assertEquals(
                "cmd game set --mode performance --downscale 0.7 com.example.game",
                ResolutionEngine.buildCmdGameSetCommand(33, "com.example.game", 0.7f, null, "performance"));
        assertEquals(
                "cmd game set --mode battery --downscale 0.75 com.example.game",
                ResolutionEngine.buildCmdGameSetCommand(33, "com.example.game", 0.75f, null, "battery"));

        // Android 14+ (API 34+): integer mode constants (2=performance, 3=battery, 4=custom)
        assertEquals(
                "cmd game set --mode 2 --downscale 0.7 com.example.game",
                ResolutionEngine.buildCmdGameSetCommand(34, "com.example.game", 0.7f, null, "performance"));
        assertEquals(
                "cmd game set --mode 2 --downscale 0.75 --fps 120 com.example.game",
                ResolutionEngine.buildCmdGameSetCommand(35, "com.example.game", 0.75f, 120, "performance"));
        assertEquals(
                "cmd game set --mode 3 --downscale disable com.example.game",
                ResolutionEngine.buildCmdGameSetCommand(34, "com.example.game", 1.0f, null, "battery"));

        // Discrete scale clamping [0.5..0.9] / disable
        assertEquals("0.5", ResolutionEngine.formatValidatedGameDownscale(0.30f));
        assertEquals("0.7", ResolutionEngine.formatValidatedGameDownscale(0.71f));
        assertEquals("0.75", ResolutionEngine.formatValidatedGameDownscale(0.73f));
        assertEquals("0.9", ResolutionEngine.formatValidatedGameDownscale(0.92f));
        assertEquals("disable", ResolutionEngine.formatValidatedGameDownscale(1.0f));

        // API < 33 must be rejected
        try {
            ResolutionEngine.buildCmdGameSetCommand(32, "com.example.game", 0.7f, null, "performance");
            fail("Expected IllegalArgumentException on API 32");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("API 33+"));
        }
    }

    // -------------------------------------------------------------------------
    // 3. Aspect-Ratio Preservation (1440x3168 @ 0.75 -> 1080x2376) & Rotation Safety
    // -------------------------------------------------------------------------

    @Test
    public void aspectRatioCalculationAndRotationSafeCanonicalDimensions() throws Exception {
        ResolutionEngine.ScaledDimensions scaled = ResolutionEngine.computeScaledDimensions(
                1440, 3168, 0.75f, 0, 0, true);
        assertEquals(1080, scaled.getWidth());
        assertEquals(2376, scaled.getHeight());
        assertEquals(0.75f, scaled.getEffectiveScale(), 0.001f);

        // Rotation-safe baseline sampled in landscape (3168x1440) canonicalizes to 1440x3168
        FakeWmHarness harness = new FakeWmHarness();
        ResolutionEngine engine = buildEngine(harness, true, new AtomicLong(5_000L));
        engine.registerDisplayBaseline(
                new ResolutionEngine.DisplayBaseline(0, 3168, 1440, 560, true, true));

        ResolutionPlan plan = engine.plan(
                ResolutionRequest.builder().displayId(0).scaleRatio(0.75f).build(), 35);
        assertEquals(ResolutionTier.GLOBAL_WM_LOGICAL_SIZE, plan.getSelectedTier());
        assertTrue("Global wm size MUST be explicitly flagged isLogicalOnly == true", plan.isLogicalOnly());
        assertTrue(plan.requiresConfirmationCountdown());
        assertEquals(1080, plan.getTargetWidth());
        assertEquals(2376, plan.getTargetHeight());
        assertEquals(2376, plan.getTargetWidthForOrientation(true));
        assertEquals(1080, plan.getTargetHeightForOrientation(true));
        assertEquals("wm size 1080x2376", plan.getPlannedCommand());
    }

    // -------------------------------------------------------------------------
    // 4. Rejects wm density < 72 (AOSP WindowManagerShellCommand Guard)
    // -------------------------------------------------------------------------

    @Test
    public void rejectsWmDensityBelow72WithoutExecutingAnyShellCommand() throws Exception {
        FakeWmHarness harness = new FakeWmHarness();
        ResolutionEngine engine = buildEngine(harness, true, new AtomicLong(10_000L));

        ResolutionRequest unsafeDensityReq = ResolutionRequest.builder()
                .displayId(0)
                .scaleRatio(0.75f)
                .customDpi(71)
                .build();

        ResolutionEngine.ResolutionApplyResult res = engine.apply(unsafeDensityReq, 35);
        assertFalse(res.isSucceeded());
        assertTrue(res.getDetail().contains("72"));
        assertTrue("Unsafe wm density < 72 must not issue any shell command", harness.shellCommands.isEmpty());

        // Density == 72 is the exact AOSP lower bound and is permitted
        ResolutionRequest minValidReq = ResolutionRequest.builder()
                .displayId(0)
                .scaleRatio(0.75f)
                .customDpi(72)
                .build();
        ResolutionPlan validPlan = engine.plan(minValidReq, 35);
        assertEquals(72, validPlan.getTargetDpi());
        assertTrue(validPlan.isLogicalOnly());
    }

    // -------------------------------------------------------------------------
    // 5. WmConfirmSession 15-Second Auto-Rollback vs Confirmed Keep
    // -------------------------------------------------------------------------

    @Test
    public void wmConfirmSessionAutoRollsBackAfter15SecondsWhenUnconfirmed() throws Exception {
        FakeWmHarness harness = new FakeWmHarness();
        AtomicLong clockMs = new AtomicLong(100_000L);
        ResolutionEngine engine = buildEngine(harness, true, clockMs);

        ResolutionRequest globalReq = ResolutionRequest.builder()
                .displayId(0)
                .scaleRatio(0.75f)
                .customDpi(420)
                .build();

        ResolutionEngine.ResolutionApplyResult result = engine.apply(globalReq, 35);
        assertTrue(result.isSucceeded());
        assertTrue(result.getPlan().isLogicalOnly());
        assertNotNull(result.getConfirmSession());

        WmConfirmSession session = result.getConfirmSession();
        assertEquals(WmConfirmSession.State.COUNTING_DOWN, session.getState());
        assertEquals(15_000L, session.getDurationMs());
        assertEquals(15_000L, session.getRemainingMs());
        assertEquals("1080x2376", harness.wmState.get("resolution:display:0|wm|size"));
        assertEquals("420", harness.wmState.get("resolution:display:0|wm|density"));

        // At 14,999ms: still counting down, NOT rolled back yet
        clockMs.addAndGet(14_999L);
        assertNull(session.poll());
        assertEquals(WmConfirmSession.State.COUNTING_DOWN, session.getState());
        assertEquals(1L, session.getRemainingMs());

        // At 15,000ms: timeout expires -> automatic RecoveryManager rollback restores wm size & density!
        clockMs.addAndGet(1L);
        RecoveryReport rollback = session.poll();
        assertNotNull(rollback);
        assertEquals(WmConfirmSession.State.TIMED_OUT_RESTORED, session.getState());
        assertEquals(RecoveryTrigger.UNCONFIRMED_TIMEOUT, rollback.getTrigger());
        assertTrue(rollback.isFullyClean());
        assertNull(harness.wmState.get("resolution:display:0|wm|size"));
        assertNull(harness.wmState.get("resolution:display:0|wm|density"));
        assertTrue(harness.shellCommands.contains("wm size reset"));
        assertTrue(harness.shellCommands.contains("wm density reset"));
    }

    @Test
    public void wmConfirmSessionKeepsResolutionWhenConfirmedWithin15Seconds() throws Exception {
        FakeWmHarness harness = new FakeWmHarness();
        AtomicLong clockMs = new AtomicLong(200_000L);
        ResolutionEngine engine = buildEngine(harness, true, clockMs);

        ResolutionEngine.ResolutionApplyResult result = engine.apply(
                ResolutionRequest.builder().displayId(0).scaleRatio(0.75f).build(), 35);
        assertTrue(result.isSucceeded());
        WmConfirmSession session = result.getConfirmSession();
        assertNotNull(session);

        // User confirms at 5 seconds
        clockMs.addAndGet(5_000L);
        assertTrue(session.confirm());
        assertEquals(WmConfirmSession.State.CONFIRMED, session.getState());
        assertTrue(session.isConfirmed());

        // Even well past 15 seconds, late poll / timeout must NOT roll back confirmed size
        clockMs.addAndGet(20_000L);
        session.poll();
        session.onTimeoutExpired();
        assertEquals(WmConfirmSession.State.CONFIRMED, session.getState());
        assertEquals("1080x2376", harness.wmState.get("resolution:display:0|wm|size"));
        assertFalse(harness.shellCommands.contains("wm size reset"));
    }

    @Test
    public void supportsIndependentInnerAndOuterDisplaySizing() throws Exception {
        FakeWmHarness harness = new FakeWmHarness();
        AtomicLong clockMs = new AtomicLong(300_000L);
        ResolutionEngine engine = buildEngine(harness, true, clockMs);

        // Display 0 (inner foldable panel): 2248x2480; Display 1 (outer cover screen): 1080x2400
        engine.registerDisplayBaseline(new ResolutionEngine.DisplayBaseline(0, 2248, 2480, 480));
        engine.registerDisplayBaseline(new ResolutionEngine.DisplayBaseline(1, 1080, 2400, 420));

        ResolutionEngine.ResolutionApplyResult innerRes = engine.apply(
                ResolutionRequest.builder().displayId(0).scaleRatio(0.75f).build(), 35);
        ResolutionEngine.ResolutionApplyResult outerRes = engine.apply(
                ResolutionRequest.builder().displayId(1).scaleRatio(0.75f).build(), 35);

        assertTrue(innerRes.isSucceeded());
        assertTrue(outerRes.isSucceeded());
        assertEquals("wm size 1686x1860", innerRes.getExecutedCommand());
        assertEquals("wm size 810x1800 -d 1", outerRes.getExecutedCommand());

        // Confirm inner panel, cancel outer panel -> only outer panel resets!
        assertTrue(innerRes.getConfirmSession().confirm());
        RecoveryReport outerRollback = outerRes.getConfirmSession().cancelAndRestore();
        assertTrue(outerRollback.isFullyClean());
        assertEquals("1686x1860", harness.wmState.get("resolution:display:0|wm|size"));
        assertNull(harness.wmState.get("resolution:display:1|wm|size"));
        assertTrue(harness.shellCommands.contains("wm size reset -d 1"));
    }
}
