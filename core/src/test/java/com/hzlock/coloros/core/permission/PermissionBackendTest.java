package com.hzlock.coloros.core.permission;

import android.content.Context;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLContext;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Comprehensive JUnit 4 test suite for Milestone 4 Part A (Permission Backends).
 */
public class PermissionBackendTest {

    // -------------------------------------------------------------------------
    // 1. Default Priority Order & Custom Reordering
    // -------------------------------------------------------------------------

    @Test
    public void defaultPriorityOrderMatchesExpectedHierarchy() {
        BackendManager manager = new BackendManager();
        List<BackendReport> reports = manager.getReports();

        assertEquals(8, reports.size());
        List<BackendId> actualOrder = new ArrayList<>();
        for (BackendReport r : reports) {
            actualOrder.add(r.getId());
        }
        assertEquals(
                Arrays.asList(
                        BackendId.NORMAL_SDK,
                        BackendId.WRITE_SETTINGS,
                        BackendId.SECURE_SETTINGS,
                        BackendId.WIRELESS_ADB,
                        BackendId.SHIZUKU,
                        BackendId.DHIZUKU,
                        BackendId.ROOT,
                        BackendId.READ_ONLY),
                actualOrder);

        // Verify Root is disabled by default in initial reports while ReadOnly is always connected.
        BackendReport rootReport = findReport(reports, BackendId.ROOT);
        assertFalse(rootReport.isUserEnabled());
        assertEquals(BackendState.DISABLED_BY_USER, rootReport.getState());
        assertFalse(rootReport.isGranted());

        BackendReport readOnlyReport = findReport(reports, BackendId.READ_ONLY);
        assertTrue(readOnlyReport.isUserEnabled());
        assertEquals(BackendState.CONNECTED, readOnlyReport.getState());
        assertTrue(readOnlyReport.isOperational());
    }

    @Test
    public void customPriorityOrderAndUserDisableOverrideSelection() {
        FakeShizukuAdapter shizukuAdapter = new FakeShizukuAdapter(true, true);
        ShizukuBackend shizuku = new ShizukuBackend(shizukuAdapter);
        WirelessAdbBackend wireless = createConnectedWirelessAdb(512);
        SecureSettingsBackend secure = createSecureSettingsBackend(new AtomicBoolean(true));

        BackendManager manager = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                new WriteSettingsBackend(),
                secure,
                wireless,
                shizuku,
                new DhizukuBackend(),
                new RootBackend(),
                new ReadOnlyBackend()));
        Context ctx = mock(Context.class);
        manager.probeAll(ctx);

        // Default: WIRELESS_ADB (40) beats SHIZUKU (50) for SHELL_EXEC.
        assertEquals(
                BackendId.WIRELESS_ADB,
                manager.selectBestFor(BackendCapability.SHELL_EXEC).orElseThrow().getId());

        // Custom priority order: put SHIZUKU ahead of WIRELESS_ADB.
        manager.setPriorityOrder(Arrays.asList(BackendId.SHIZUKU, BackendId.WIRELESS_ADB));
        assertEquals(
                BackendId.SHIZUKU,
                manager.selectBestFor(BackendCapability.SHELL_EXEC).orElseThrow().getId());

        // Disabling SHIZUKU falls back cleanly to WIRELESS_ADB.
        manager.setBackendEnabled(BackendId.SHIZUKU, false);
        assertEquals(
                BackendId.WIRELESS_ADB,
                manager.selectBestFor(BackendCapability.SHELL_EXEC).orElseThrow().getId());
        assertEquals(
                BackendState.DISABLED_BY_USER,
                findReport(manager.getReports(), BackendId.SHIZUKU).getState());
    }

    // -------------------------------------------------------------------------
    // 2. Root Strictly Disabled by Default & Never Probed Without Opt-In
    // -------------------------------------------------------------------------

    @Test
    public void rootStrictlyDisabledByDefaultAndNeverProbedWithoutOptIn() {
        AtomicInteger findSuCalls = new AtomicInteger(0);
        AtomicInteger runSuCalls = new AtomicInteger(0);
        RootBackend.SuExecutor spySu = new RootBackend.SuExecutor() {
            @Override
            public String findSuBinary() {
                findSuCalls.incrementAndGet();
                return "/system/bin/su";
            }

            @Override
            public ExecResult runSuCommand(String suBinary, String command, long timeoutMs) {
                runSuCalls.incrementAndGet();
                return ExecResult.success(BackendId.ROOT, "uid=0(root)", 5L);
            }
        };

        RootBackend root = new RootBackend(spySu);
        Context ctx = mock(Context.class);

        // Before opt-in: probe, initialize, and executeShell must NEVER touch su.
        assertFalse(root.isRootOptIn());
        assertEquals(BackendState.DISABLED_BY_USER, root.getState());
        assertEquals(BackendState.DISABLED_BY_USER, root.probe(ctx));
        assertEquals(BackendState.DISABLED_BY_USER, root.initialize(ctx));
        assertFalse(root.executeShell("id", 1000L).isOk());
        assertEquals(0, findSuCalls.get());
        assertEquals(0, runSuCalls.get());

        // Even inside BackendManager.probeAll(), Root must be completely skipped until opt-in.
        BackendManager manager = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                new WriteSettingsBackend(),
                new SecureSettingsBackend(),
                new WirelessAdbBackend(),
                new ShizukuBackend(),
                new DhizukuBackend(),
                root,
                new ReadOnlyBackend()));
        manager.probeAll(ctx);
        assertEquals(0, findSuCalls.get());
        assertEquals(0, runSuCalls.get());
        assertFalse(manager.isRootOptIn());
        assertFalse(manager.selectBestFor(BackendCapability.ROOT_EXEC).isPresent());

        // After explicit opt-in: probe finds binary passively (AVAILABLE) without running su -c yet!
        manager.setRootOptIn(true);
        assertTrue(manager.isRootOptIn());
        manager.probeAll(ctx);
        assertEquals(1, findSuCalls.get());
        assertEquals(0, runSuCalls.get()); // Passive probe never triggers a su dialog!
        assertEquals(BackendState.AVAILABLE, root.getState());
        assertFalse(manager.selectBestFor(BackendCapability.ROOT_EXEC).isPresent());

        // Explicit initialize verifies uid=0 and transitions to CONNECTED.
        assertEquals(BackendState.CONNECTED, root.initialize(ctx));
        assertEquals(1, runSuCalls.get());
        assertTrue(root.isConnected());
        assertEquals(
                BackendId.ROOT,
                manager.selectBestFor(BackendCapability.ROOT_EXEC).orElseThrow().getId());

        // Opting back out immediately disables Root again.
        manager.setRootOptIn(false);
        assertFalse(root.isConnected());
        assertEquals(BackendState.DISABLED_BY_USER, root.getState());
        assertFalse(manager.selectBestFor(BackendCapability.ROOT_EXEC).isPresent());
    }

    @Test
    public void managerNeverProbesMockRootBackendWithoutOptIn() {
        PermissionBackend mockRoot = mock(PermissionBackend.class);
        when(mockRoot.getId()).thenReturn(BackendId.ROOT);
        when(mockRoot.getDefaultPriority()).thenReturn(70);
        when(mockRoot.getState()).thenReturn(BackendState.DISABLED_BY_USER);
        when(mockRoot.getCapabilities()).thenReturn(EnumSet.of(BackendCapability.ROOT_EXEC, BackendCapability.SHELL_EXEC));
        when(mockRoot.buildReport()).thenReturn(new BackendReport(
                BackendId.ROOT, "Root", BackendState.DISABLED_BY_USER, 70, false, false,
                EnumSet.of(BackendCapability.ROOT_EXEC), "opt-in", null, 0L, false));

        BackendManager manager = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                mockRoot,
                new ReadOnlyBackend()));
        Context ctx = mock(Context.class);

        manager.probeAll(ctx);
        verify(mockRoot, never()).probe(ctx);
        verify(mockRoot, never()).initialize(ctx);
    }

    // -------------------------------------------------------------------------
    // 3. Zero Silent Privilege Escalation
    // -------------------------------------------------------------------------

    @Test
    public void zeroSilentEscalationNeverSelectsDeniedOrUngrantedBackends() {
        Context ctx = mock(Context.class);
        WriteSettingsBackend writeSettings = createWriteSettingsBackend(new AtomicBoolean(false));
        SecureSettingsBackend secureSettings = createSecureSettingsBackend(new AtomicBoolean(false));
        FakeShizukuAdapter deniedShizukuAdapter = new FakeShizukuAdapter(true, false);
        ShizukuBackend shizuku = new ShizukuBackend(deniedShizukuAdapter);
        WirelessAdbBackend unpairedWireless = new WirelessAdbBackend();
        DhizukuBackend deniedDhizuku = createDhizukuBackend(true, false);
        RootBackend disabledRoot = new RootBackend();

        BackendManager manager = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                writeSettings,
                secureSettings,
                unpairedWireless,
                shizuku,
                deniedDhizuku,
                disabledRoot,
                new ReadOnlyBackend()));
        manager.probeAll(ctx);

        // Read-only / normal SDK operations succeed with zero privilege escalation.
        assertEquals(
                BackendId.NORMAL_SDK,
                manager.selectBestFor(BackendCapability.READ_SETTINGS).orElseThrow().getId());

        // Every privileged capability MUST return empty — zero silent escalation!
        assertFalse(manager.selectBestFor(BackendCapability.WRITE_SYSTEM_SETTINGS).isPresent());
        assertFalse(manager.selectBestFor(BackendCapability.WRITE_SECURE_SETTINGS).isPresent());
        assertFalse(manager.selectBestFor(BackendCapability.SHELL_EXEC).isPresent());
        assertFalse(manager.selectBestFor(BackendCapability.GAME_MODE_CMD).isPresent());
        assertFalse(manager.selectBestFor(BackendCapability.WM_DISPLAY_CONTROL).isPresent());
        assertFalse(manager.selectBestFor(BackendCapability.DPM_GLOBAL_ALLOWLIST).isPresent());
        assertFalse(manager.selectBestFor(BackendCapability.ROOT_EXEC).isPresent());

        // Attempting one-shot grant when no privileged backend is authorized fails cleanly with manual ADB hint.
        ExecResult grantAttempt =
                manager.grantWriteSecureSettingsViaPrivilegedBackend(ctx, "com.hzlock.coloros");
        assertFalse(grantAttempt.isOk());
        assertNotNull(grantAttempt.getError());
        assertTrue(grantAttempt.getError().contains("adb shell pm grant com.hzlock.coloros"));
        assertEquals(0, deniedShizukuAdapter.shellCalls.get());
    }

    // -------------------------------------------------------------------------
    // 4. Preference for Persistent SecureSettingsBackend Over ShizukuBackend
    // -------------------------------------------------------------------------

    @Test
    public void prefersPersistentSecureSettingsOverShizukuWhenBothSatisfyCapability() {
        Context ctx = mock(Context.class);
        SecureSettingsBackend secure = createSecureSettingsBackend(new AtomicBoolean(true));
        ShizukuBackend shizuku = new ShizukuBackend(new FakeShizukuAdapter(true, true));

        BackendManager manager = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                new WriteSettingsBackend(),
                secure,
                new WirelessAdbBackend(),
                shizuku,
                new DhizukuBackend(),
                new RootBackend(),
                new ReadOnlyBackend()));
        manager.probeAll(ctx);

        // Under default priorities (30 vs 50), SecureSettings wins for all shared capabilities.
        assertEquals(
                BackendId.SECURE_SETTINGS,
                manager.selectBestFor(BackendCapability.WRITE_SECURE_SETTINGS).orElseThrow().getId());
        assertEquals(
                BackendId.SECURE_SETTINGS,
                manager.selectBestFor(BackendCapability.WRITE_GLOBAL_SETTINGS).orElseThrow().getId());
        assertEquals(
                BackendId.SECURE_SETTINGS,
                manager.selectBestFor(BackendCapability.WM_DISPLAY_CONTROL).orElseThrow().getId());

        // Even on an equal priority tie, non-persistent SecureSettings still beats persistent Shizuku.
        manager.setPriority(BackendId.SECURE_SETTINGS, 50);
        manager.setPriority(BackendId.SHIZUKU, 50);
        assertEquals(
                BackendId.SECURE_SETTINGS,
                manager.selectBestFor(BackendCapability.WRITE_SECURE_SETTINGS).orElseThrow().getId());

        // Capabilities unique to Shizuku (GAME_MODE_CMD, BINDER_SHELL_PROXY) still select Shizuku.
        assertEquals(
                BackendId.SHIZUKU,
                manager.selectBestFor(BackendCapability.GAME_MODE_CMD).orElseThrow().getId());
        assertEquals(
                BackendId.SHIZUKU,
                manager.selectBestFor(BackendCapability.BINDER_SHELL_PROXY).orElseThrow().getId());
    }

    // -------------------------------------------------------------------------
    // 5. One-Shot WRITE_SECURE_SETTINGS Grant Flow & Subsequent Transition
    // -------------------------------------------------------------------------

    @Test
    public void oneShotGrantTransitionsSubsequentOpsToPersistentSecureSettings() {
        Context ctx = mock(Context.class);
        AtomicBoolean secureGranted = new AtomicBoolean(false);
        SecureSettingsBackend secure = createSecureSettingsBackend(secureGranted);

        FakeShizukuAdapter shizukuAdapter = new FakeShizukuAdapter(true, true);
        shizukuAdapter.shellHandler = cmd -> {
            if ("pm grant com.hzlock.coloros android.permission.WRITE_SECURE_SETTINGS".equals(cmd)) {
                secureGranted.set(true);
                return ShizukuHostAdapter.ShellOutput.success("");
            }
            return ShizukuHostAdapter.ShellOutput.failure(1, "", "unexpected cmd", "unexpected cmd");
        };
        ShizukuBackend shizuku = new ShizukuBackend(shizukuAdapter);

        BackendManager manager = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                new WriteSettingsBackend(),
                secure,
                new WirelessAdbBackend(),
                shizuku,
                new DhizukuBackend(),
                new RootBackend(),
                new ReadOnlyBackend()));
        manager.probeAll(ctx);

        // Before one-shot grant: only Shizuku can satisfy WRITE_SECURE_SETTINGS.
        assertEquals(BackendState.PERMISSION_DENIED, secure.getState());
        assertEquals(
                BackendId.SHIZUKU,
                manager.selectBestFor(BackendCapability.WRITE_SECURE_SETTINGS).orElseThrow().getId());

        // Execute one-shot grant via already-authorized Shizuku.
        ExecResult grantRes = manager.grantWriteSecureSettingsViaPrivilegedBackend(ctx, "com.hzlock.coloros");
        assertTrue(grantRes.isOk());
        assertEquals(BackendId.SECURE_SETTINGS, grantRes.getBackendId());
        assertEquals(BackendState.CONNECTED, secure.getState());

        // Subsequent operations immediately transition to persistent SecureSettingsBackend!
        assertEquals(
                BackendId.SECURE_SETTINGS,
                manager.selectBestFor(BackendCapability.WRITE_SECURE_SETTINGS).orElseThrow().getId());
        assertEquals(
                BackendId.SECURE_SETTINGS,
                manager.selectBestFor(BackendCapability.WM_DISPLAY_CONTROL).orElseThrow().getId());

        // Even after Shizuku disconnects, persistent SecureSettingsBackend keeps working!
        shizukuAdapter.simulateBinderDeath();
        assertEquals(BackendState.DISCONNECTED, shizuku.getState());
        assertEquals(
                BackendId.SECURE_SETTINGS,
                manager.selectBestFor(BackendCapability.WRITE_SECURE_SETTINGS).orElseThrow().getId());
    }

    @Test
    public void oneShotGrantRejectsInvalidPackageNameAndVerifiesActualGrant() {
        Context ctx = mock(Context.class);
        AtomicBoolean secureGranted = new AtomicBoolean(false);
        SecureSettingsBackend secure = createSecureSettingsBackend(secureGranted);
        FakeShizukuAdapter shizukuAdapter = new FakeShizukuAdapter(true, true);
        // Simulate a ROM where pm grant exits 0 but does NOT actually grant permission.
        shizukuAdapter.shellHandler = cmd -> ShizukuHostAdapter.ShellOutput.success("");
        ShizukuBackend shizuku = new ShizukuBackend(shizukuAdapter);

        BackendManager manager = new BackendManager(Arrays.asList(
                new NormalSdkBackend(), secure, shizuku, new ReadOnlyBackend()));
        manager.probeAll(ctx);

        // Command-injection package name must be rejected before running any shell command.
        ExecResult badPkg = manager.grantWriteSecureSettingsViaPrivilegedBackend(ctx, "com.evil; rm -rf /");
        assertFalse(badPkg.isOk());
        assertEquals(0, shizukuAdapter.shellCalls.get());

        // Honest verification: pm grant exited 0, but re-probe still reports PERMISSION_DENIED -> failure!
        ExecResult unverified = manager.grantWriteSecureSettingsViaPrivilegedBackend(ctx, "com.hzlock.coloros");
        assertFalse(unverified.isOk());
        assertEquals(1, shizukuAdapter.shellCalls.get());
        assertNotNull(unverified.getError());
        assertTrue(unverified.getError().contains("verification remained"));
    }

    // -------------------------------------------------------------------------
    // 6. Shizuku Disconnect Degradation & Health Listeners
    // -------------------------------------------------------------------------

    @Test
    public void shizukuDisconnectDegradesCleanlyToNextGrantedBackendAndNotifiesListeners() {
        Context ctx = mock(Context.class);
        WriteSettingsBackend writeSettings = createWriteSettingsBackend(new AtomicBoolean(true));
        WirelessAdbBackend wireless = createConnectedWirelessAdb(1024);
        FakeShizukuAdapter shizukuAdapter = new FakeShizukuAdapter(true, true);
        ShizukuBackend shizuku = new ShizukuBackend(shizukuAdapter);

        BackendManager manager = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                writeSettings,
                createSecureSettingsBackend(new AtomicBoolean(false)),
                wireless,
                shizuku,
                new DhizukuBackend(),
                new RootBackend(),
                new ReadOnlyBackend()));
        // Prefer Shizuku ahead of WirelessAdb to verify degradation on Shizuku drop.
        manager.setPriorityOrder(Arrays.asList(
                BackendId.NORMAL_SDK,
                BackendId.WRITE_SETTINGS,
                BackendId.SHIZUKU,
                BackendId.WIRELESS_ADB,
                BackendId.READ_ONLY));
        manager.probeAll(ctx);

        List<BackendId> disconnectedEvents = new ArrayList<>();
        List<BackendState> shizukuTransitions = new ArrayList<>();
        manager.addHealthListener(new BackendManager.HealthListener() {
            @Override
            public void onBackendStateChanged(
                    BackendId id, BackendState previousState, BackendState newState, String reason) {
                if (id == BackendId.SHIZUKU) {
                    shizukuTransitions.add(newState);
                }
            }

            @Override
            public void onBackendDisconnected(BackendId id, String reason) {
                disconnectedEvents.add(id);
            }
        });

        assertEquals(
                BackendId.SHIZUKU,
                manager.selectBestFor(BackendCapability.SHELL_EXEC).orElseThrow().getId());

        // Shizuku Binder dies unexpectedly.
        shizukuAdapter.simulateBinderDeath();

        assertEquals(BackendState.DISCONNECTED, shizuku.getState());
        assertTrue(disconnectedEvents.contains(BackendId.SHIZUKU));
        assertTrue(shizukuTransitions.contains(BackendState.DISCONNECTED));

        // SHELL_EXEC degrades cleanly to already-connected WirelessAdb.
        assertEquals(
                BackendId.WIRELESS_ADB,
                manager.selectBestFor(BackendCapability.SHELL_EXEC).orElseThrow().getId());

        // If WirelessAdb also disconnects, WRITE_SYSTEM_SETTINGS still degrades to WriteSettings,
        // and READ_SETTINGS still works via NormalSdk (and ultimately ReadOnly).
        wireless.release();
        assertFalse(manager.selectBestFor(BackendCapability.SHELL_EXEC).isPresent());
        assertEquals(
                BackendId.WRITE_SETTINGS,
                manager.selectBestFor(BackendCapability.WRITE_SYSTEM_SETTINGS).orElseThrow().getId());
        assertEquals(
                BackendId.NORMAL_SDK,
                manager.selectBestFor(BackendCapability.READ_SETTINGS).orElseThrow().getId());
    }

    // -------------------------------------------------------------------------
    // 7. Dhizuku Honest AOSP Capability Boundary
    // -------------------------------------------------------------------------

    @Test
    public void dhizukuHonestCapabilityBoundaryRejectsUnsupportedDisplayAndShellOps() {
        Context ctx = mock(Context.class);
        DhizukuBackend dhizuku = createDhizukuBackend(true, true);

        BackendManager manager = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                createWriteSettingsBackend(new AtomicBoolean(false)),
                createSecureSettingsBackend(new AtomicBoolean(false)),
                new WirelessAdbBackend(),
                new ShizukuBackend(),
                dhizuku,
                new RootBackend(),
                new ReadOnlyBackend()));
        manager.probeAll(ctx);

        assertTrue(dhizuku.isConnected());

        // Capabilities strictly limited to READ_SETTINGS + DPM_GLOBAL_ALLOWLIST.
        assertEquals(
                EnumSet.of(BackendCapability.READ_SETTINGS, BackendCapability.DPM_GLOBAL_ALLOWLIST),
                dhizuku.getCapabilities());

        // Manager MUST accept Dhizuku ONLY for DPM_GLOBAL_ALLOWLIST (and READ_SETTINGS behind NormalSdk),
        // and MUST REJECT Dhizuku for display/game/wm/shell/grant capabilities!
        assertEquals(
                BackendId.DHIZUKU,
                manager.selectBestFor(BackendCapability.DPM_GLOBAL_ALLOWLIST).orElseThrow().getId());
        assertFalse(manager.selectBestFor(BackendCapability.GAME_MODE_CMD).isPresent());
        assertFalse(manager.selectBestFor(BackendCapability.WRITE_SYSTEM_SETTINGS).isPresent());
        assertFalse(manager.selectBestFor(BackendCapability.WRITE_SECURE_SETTINGS).isPresent());
        assertFalse(manager.selectBestFor(BackendCapability.WRITE_GLOBAL_SETTINGS).isPresent());
        assertFalse(manager.selectBestFor(BackendCapability.SHELL_EXEC).isPresent());
        assertFalse(manager.selectBestFor(BackendCapability.WM_DISPLAY_CONTROL).isPresent());
        assertFalse(manager.selectBestFor(BackendCapability.GRANT_SECURE_SETTINGS).isPresent());

        // Direct write checks: allowlisted Global key succeeds; System/Secure/non-allowlisted Global rejected!
        ExecResult allowedGlobal = dhizuku.writeSetting(ctx, SettingNamespace.GLOBAL, "adb_wifi_enabled", "1");
        assertTrue(allowedGlobal.isOk());

        ExecResult deniedSystem = dhizuku.writeSetting(ctx, SettingNamespace.SYSTEM, "peak_refresh_rate", "120.0");
        assertFalse(deniedSystem.isOk());
        assertTrue(deniedSystem.getError().contains("DevicePolicyManagerService"));

        ExecResult deniedSecure = dhizuku.writeSetting(ctx, SettingNamespace.SECURE, "match_content_frame_rate", "0");
        assertFalse(deniedSecure.isOk());

        ExecResult deniedNonAllowlistedGlobal =
                dhizuku.writeSetting(ctx, SettingNamespace.GLOBAL, "window_animation_scale", "0.5");
        assertFalse(deniedNonAllowlistedGlobal.isOk());
        assertTrue(deniedNonAllowlistedGlobal.getError().contains("GLOBAL_SETTINGS_ALLOWLIST"));

        assertFalse(dhizuku.executeShell("cmd game set --fps 120 com.example.game", 1000L).isOk());
        assertFalse(dhizuku.transactBinder("display", "android.hardware.display.IDisplayManager", 1, null, 1000L).isOk());
    }

    // -------------------------------------------------------------------------
    // 8. Timeout Enforcement & Recovery Behavior (Shizuku, Root, Wireless ADB)
    // -------------------------------------------------------------------------

    @Test
    public void shizukuCallTimeoutAndRecoveryBehavior() {
        AtomicBoolean shouldHang = new AtomicBoolean(true);
        CountDownLatch hangStarted = new CountDownLatch(1);
        FakeShizukuAdapter adapter = new FakeShizukuAdapter(true, true);
        adapter.shellHandler = cmd -> {
            if (shouldHang.get()) {
                hangStarted.countDown();
                try {
                    Thread.sleep(5_000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }
            return ShizukuHostAdapter.ShellOutput.success("recovered:" + cmd);
        };
        adapter.transactHandler = (svc, desc, code, payload, flags) -> {
            if (shouldHang.get()) {
                try {
                    Thread.sleep(5_000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }
            return ShizukuHostAdapter.RemoteTransactResult.success(new byte[]{1, 2, 3});
        };

        ShizukuBackend shizuku = new ShizukuBackend(adapter);
        shizuku.probe(mock(Context.class));
        assertTrue(shizuku.isConnected());

        // First shell call hangs -> strict timeout triggered quickly.
        ExecResult timedOutShell = shizuku.executeShell("slow_cmd", 120L);
        assertFalse(timedOutShell.isOk());
        assertTrue(timedOutShell.isTimedOut());
        assertEquals(BackendId.SHIZUKU, timedOutShell.getBackendId());

        // Binder transact timeout also enforces deadline cleanly.
        ExecResult timedOutBinder = shizuku.transactBinder("display", "IDisplayManager", 7, null, 120L);
        assertFalse(timedOutBinder.isOk());
        assertTrue(timedOutBinder.isTimedOut());

        // Subsequent fast calls recover cleanly while Shizuku binder remains alive!
        shouldHang.set(false);
        ExecResult recoveredShell = shizuku.executeShell("echo ok", 1_000L);
        assertTrue(recoveredShell.isOk());
        assertFalse(recoveredShell.isTimedOut());
        assertEquals("recovered:echo ok", recoveredShell.getStdout());

        ExecResult recoveredBinder = shizuku.transactBinder("display", "IDisplayManager", 7, null, 1_000L);
        assertTrue(recoveredBinder.isOk());
        assertEquals(3, recoveredBinder.getReplyBytes().length);
    }

    @Test
    public void rootBackendTimeoutDestroysProcessCleanlyAndRecovers() {
        AtomicBoolean firstCallTimeout = new AtomicBoolean(true);
        AtomicBoolean processDestroyed = new AtomicBoolean(false);
        RootBackend.SuExecutor fakeSu = new RootBackend.SuExecutor() {
            @Override
            public String findSuBinary() {
                return "/system/bin/su";
            }

            @Override
            public ExecResult runSuCommand(String suBinary, String command, long timeoutMs) {
                if ("id".equals(command)) {
                    return ExecResult.success(BackendId.ROOT, "uid=0(root)", 2L);
                }
                if (firstCallTimeout.getAndSet(false)) {
                    processDestroyed.set(true);
                    return ExecResult.timeout(BackendId.ROOT, "Root command timed out after " + timeoutMs + "ms", timeoutMs);
                }
                return ExecResult.success(BackendId.ROOT, "ok:" + command, 3L);
            }
        };

        RootBackend root = new RootBackend(fakeSu);
        Context ctx = mock(Context.class);
        root.setRootOptIn(true);
        assertEquals(BackendState.CONNECTED, root.initialize(ctx));

        ExecResult timedOut = root.executeShell("sleep 60", 100L);
        assertFalse(timedOut.isOk());
        assertTrue(timedOut.isTimedOut());
        assertTrue(processDestroyed.get());

        // Recovers on next command without losing connected state.
        ExecResult recovered = root.executeShell("settings get system peak_refresh_rate", 1000L);
        assertTrue(recovered.isOk());
        assertFalse(recovered.isTimedOut());
        assertEquals("ok:settings get system peak_refresh_rate", recovered.getStdout());
    }

    // -------------------------------------------------------------------------
    // 9. Wireless ADB Pure-Java Protocol, Chunked maxData Framing & Per-Session SSLContext
    // -------------------------------------------------------------------------

    @Test
    public void wirelessAdbZeroSilentPairingAndChunkedMaxDataFlowControl() throws Exception {
        // 1) Zero silent pairing on probe().
        WirelessAdbBackend fresh = new WirelessAdbBackend();
        assertEquals(WirelessAdbBackend.PairingState.UNPAIRED, fresh.getPairingState());
        assertEquals(BackendState.PERMISSION_DENIED, fresh.probe(mock(Context.class)));
        assertEquals(WirelessAdbBackend.PairingState.UNPAIRED, fresh.getPairingState());

        // PairingConfig validates API >= 30 and local host.
        WirelessAdbBackend.PairingConfig oldApiCfg = new WirelessAdbBackend.PairingConfig(
                "127.0.0.1", 37123, "123456", "smoothnya", 1000L, 29);
        ExecResult oldApiRes = fresh.pairExplicitly(oldApiCfg);
        assertFalse(oldApiRes.isOk());
        assertTrue(oldApiRes.getError().contains("API 30"));

        WirelessAdbBackend.PairingConfig remoteHostCfg = new WirelessAdbBackend.PairingConfig(
                "8.8.8.8", 37123, "123456", "smoothnya", 1000L, 34);
        ExecResult remoteRes = fresh.pairExplicitly(remoteHostCfg);
        assertFalse(remoteRes.isOk());
        assertTrue(remoteRes.getError().contains("non-local host"));

        // 2) Pure-Java ADB TCP transport: handshake + strict chunked maxData + A_OKAY flow control.
        InMemoryAdbTransport transport = new InMemoryAdbTransport(256);
        WirelessAdbBackend adb = new WirelessAdbBackend(() -> transport);
        WirelessAdbBackend.ConnectionConfig connCfg = new WirelessAdbBackend.ConnectionConfig(
                "127.0.0.1", 40123, "smoothnya", 2000L, 2000L, 1024, false);
        adb.markPairedForEndpoint(connCfg);

        // Queue peer A_CNXN with maxData=256.
        transport.enqueueRead(new WirelessAdbBackend.AdbFrame(
                WirelessAdbBackend.A_CNXN,
                WirelessAdbBackend.A_VERSION_SKIP_CHECKSUM,
                256,
                "device::ro.product.name=test\u0000".getBytes(StandardCharsets.UTF_8),
                true));
        ExecResult connRes = adb.connect(connCfg);
        assertTrue(connRes.isOk());
        assertTrue(adb.isConnected());
        assertEquals(256, adb.getNegotiatedMaxData());
        assertEquals(WirelessAdbBackend.PairingState.CONNECTED, adb.getPairingState());

        // Write 700 bytes across negotiated maxData=256 -> MUST split into 3 chunks (256, 256, 188)
        // and await A_OKAY after EVERY single A_WRTE chunk!
        transport.sentFrames.clear();
        transport.autoAckWriteStream(7, 42);
        byte[] largePayload = new byte[700];
        Arrays.fill(largePayload, (byte) 'A');
        int chunkCount = adb.writeStreamChunked(7, 42, largePayload, 2000L);
        assertEquals(3, chunkCount);
        assertEquals(3, transport.sentFrames.size());
        assertEquals(256, transport.sentFrames.get(0).dataLength);
        assertEquals(256, transport.sentFrames.get(1).dataLength);
        assertEquals(188, transport.sentFrames.get(2).dataLength);
        assertEquals(3, transport.okayAcksDelivered.get());

        // 3) Per-session SSLContext & 524-byte AndroidPubkey encoding check.
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();
        X509Certificate cert = mock(X509Certificate.class);
        when(cert.getPublicKey()).thenReturn(kp.getPublic());
        WirelessAdbBackend.KeyMaterial keys = new WirelessAdbBackend.KeyMaterial(
                kp.getPrivate(), cert, (RSAPublicKey) kp.getPublic(), "smoothnya@unit");

        SSLContext s1 = WirelessAdbBackend.createSessionSslContext(keys);
        SSLContext s2 = WirelessAdbBackend.createSessionSslContext(keys);
        assertNotNull(s1);
        assertNotNull(s2);
        assertNotSame("SSLContext must be created fresh per session, never cached statically", s1, s2);

        byte[] encodedPub = WirelessAdbBackend.encodeAndroidRsaPublicKey((RSAPublicKey) kp.getPublic(), "smoothnya@unit");
        String pubStr = new String(encodedPub, StandardCharsets.UTF_8);
        assertTrue(pubStr.endsWith(" smoothnya@unit\u0000"));
        byte[] peerInfo = WirelessAdbBackend.buildPairingPeerInfo((RSAPublicKey) kp.getPublic(), "smoothnya@unit");
        assertEquals(WirelessAdbBackend.PEER_INFO_SIZE, peerInfo.length);
        assertEquals(WirelessAdbBackend.PEER_INFO_TYPE_RSA_PUB_KEY, peerInfo[0]);
    }

    @Test
    public void wirelessAdbShellExecutionExtractsExitCodeAndHandlesTimeoutDisconnect() {
        ShellMockAdbTransport transport = new ShellMockAdbTransport(1024);
        WirelessAdbBackend adb = new WirelessAdbBackend(() -> transport);
        WirelessAdbBackend.ConnectionConfig cfg = new WirelessAdbBackend.ConnectionConfig(
                "127.0.0.1", 42222, "smoothnya", 1000L, 1000L, 1024, false);
        adb.markPairedForEndpoint(cfg);
        assertTrue(adb.connect(cfg).isOk());

        // Successful shell command (exit code 0)
        transport.nextOutput = "120.0\n";
        transport.nextExitCode = 0;
        ExecResult okRes = adb.executeShell("settings get system peak_refresh_rate", 1000L);
        assertTrue(okRes.isOk());
        assertEquals(0, okRes.getExitCode());
        assertEquals("120.0", okRes.getStdout());

        // Failing shell command (exit code 255)
        transport.nextOutput = "Error: unknown package\n";
        transport.nextExitCode = 255;
        ExecResult failRes = adb.executeShell("pm grant missing.pkg android.permission.WRITE_SECURE_SETTINGS", 1000L);
        assertFalse(failRes.isOk());
        assertEquals(255, failRes.getExitCode());
        assertEquals("Error: unknown package", failRes.getStdout());

        // Hung command triggers timeout and transitions backend to DISCONNECTED + notifies HealthListener.
        BackendManager manager = new BackendManager(Arrays.asList(
                new NormalSdkBackend(), adb, new ReadOnlyBackend()));
        List<BackendId> disconnects = new ArrayList<>();
        manager.addHealthListener(new BackendManager.HealthListener() {
            @Override
            public void onBackendStateChanged(
                    BackendId id, BackendState previousState, BackendState newState, String reason) {}

            @Override
            public void onBackendDisconnected(BackendId id, String reason) {
                disconnects.add(id);
            }
        });
        transport.hangReads = true;
        ExecResult timeoutRes = adb.executeShell("sleep 30", 120L);
        assertFalse(timeoutRes.isOk());
        assertTrue(timeoutRes.isTimedOut());
        assertEquals(BackendState.DISCONNECTED, adb.getState());
        assertFalse(adb.isConnected());
        assertTrue(disconnects.contains(BackendId.WIRELESS_ADB));
    }

    @Test
    public void writeSettingsAndSecureSettingsEnforceNamespaceBoundariesAndGrantCommandValidation() {
        Context ctx = mock(Context.class);
        WriteSettingsBackend writeSettings = createWriteSettingsBackend(new AtomicBoolean(true));
        SecureSettingsBackend secureSettings = createSecureSettingsBackend(new AtomicBoolean(true));
        writeSettings.probe(ctx);
        secureSettings.probe(ctx);

        // WriteSettingsBackend allows SYSTEM only.
        assertTrue(writeSettings.writeSetting(ctx, SettingNamespace.SYSTEM, "peak_refresh_rate", "120.0").isOk());
        assertFalse(writeSettings.writeSetting(ctx, SettingNamespace.SECURE, "match_content_frame_rate", "0").isOk());
        assertFalse(writeSettings.writeSetting(ctx, SettingNamespace.GLOBAL, "adb_wifi_enabled", "1").isOk());

        // SecureSettingsBackend allows SECURE and GLOBAL only, plus window Binder control.
        assertTrue(secureSettings.writeSetting(ctx, SettingNamespace.SECURE, "match_content_frame_rate", "0").isOk());
        assertTrue(secureSettings.writeSetting(ctx, SettingNamespace.GLOBAL, "window_animation_scale", "0.5").isOk());
        assertFalse(secureSettings.writeSetting(ctx, SettingNamespace.SYSTEM, "peak_refresh_rate", "120.0").isOk());
        assertTrue(secureSettings.transactBinder("window", "android.view.IWindowManager", 1, null, 1000L).isOk());
        assertFalse(secureSettings.transactBinder("game", "android.app.IGameManagerService", 1, null, 1000L).isOk());

        // ADB grant helper validation.
        assertEquals(
                "adb shell pm grant com.hzlock.coloros android.permission.WRITE_SECURE_SETTINGS",
                SecureSettingsBackend.getAdbGrantCommand("com.hzlock.coloros"));
        boolean threwOnInjection = false;
        try {
            SecureSettingsBackend.getAdbGrantCommand("com.hzlock.coloros && reboot");
        } catch (IllegalArgumentException expected) {
            threwOnInjection = true;
        }
        assertTrue(threwOnInjection);
    }

    @Test
    public void rootProcessCleanDestroyHelperEscalatesToDestroyForciblyOnStubbornProcess() throws Exception {
        Process stubborn = mock(Process.class);
        when(stubborn.waitFor(200L, TimeUnit.MILLISECONDS)).thenReturn(false);

        RootBackend.ProcessSuExecutor.destroyProcessCleanly(stubborn);

        verify(stubborn).destroy();
        verify(stubborn).destroyForcibly();
    }

    // -------------------------------------------------------------------------
    // Helpers & Fakes
    // -------------------------------------------------------------------------

    private static BackendReport findReport(List<BackendReport> reports, BackendId id) {
        for (BackendReport r : reports) {
            if (r.getId() == id) {
                return r;
            }
        }
        throw new AssertionError("Report not found for " + id);
    }

    private static WriteSettingsBackend createWriteSettingsBackend(AtomicBoolean granted) {
        return new WriteSettingsBackend(new WriteSettingsBackend.Operations() {
            @Override
            public boolean canWrite(Context context) {
                return granted.get();
            }

            @Override
            public ExecResult read(Context context, SettingNamespace namespace, String key) {
                return ExecResult.settingFound(BackendId.WRITE_SETTINGS, "120.0", 1L);
            }

            @Override
            public ExecResult writeSystem(Context context, String key, String value) {
                return ExecResult.success(BackendId.WRITE_SETTINGS, value, 1L);
            }

            @Override
            public ExecResult deleteSystem(Context context, String key) {
                return ExecResult.success(BackendId.WRITE_SETTINGS, "1", 1L);
            }
        });
    }

    private static SecureSettingsBackend createSecureSettingsBackend(AtomicBoolean granted) {
        return new SecureSettingsBackend(new SecureSettingsBackend.Operations() {
            @Override
            public boolean isPermissionGranted(Context context) {
                return granted.get();
            }

            @Override
            public ExecResult read(Context context, SettingNamespace namespace, String key) {
                return ExecResult.settingFound(BackendId.SECURE_SETTINGS, "0", 1L);
            }

            @Override
            public ExecResult write(Context context, SettingNamespace namespace, String key, String value) {
                return ExecResult.success(BackendId.SECURE_SETTINGS, value, 1L);
            }

            @Override
            public ExecResult delete(Context context, SettingNamespace namespace, String key) {
                return ExecResult.success(BackendId.SECURE_SETTINGS, "1", 1L);
            }

            @Override
            public ExecResult transactWindow(String descriptor, int txCode, byte[] payload, long timeoutMs) {
                return ExecResult.binderSuccess(BackendId.SECURE_SETTINGS, new byte[0], 1L);
            }
        });
    }

    private static DhizukuBackend createDhizukuBackend(boolean providerPresent, boolean granted) {
        return new DhizukuBackend(new DhizukuBackend.DhizukuBridge() {
            private boolean alive = providerPresent && granted;

            @Override
            public DhizukuBackend.ProbeInfo probe(Context context) {
                return new DhizukuBackend.ProbeInfo(
                        providerPresent,
                        alive,
                        granted,
                        providerPresent ? DhizukuBackend.DEFAULT_DHIZUKU_PACKAGE : null,
                        granted ? null : "Dhizuku permission not granted");
            }

            @Override
            public DhizukuBackend.ProbeInfo initialize(Context context) {
                return probe(context);
            }

            @Override
            public boolean isAlive() {
                return alive;
            }

            @Override
            public ExecResult readSetting(Context context, SettingNamespace namespace, String key) {
                return ExecResult.settingFound(BackendId.DHIZUKU, "0", 1L);
            }

            @Override
            public ExecResult setAllowlistedGlobalSetting(Context context, String key, String value) {
                return ExecResult.success(BackendId.DHIZUKU, value, 1L);
            }

            @Override
            public void release() {
                alive = false;
            }
        });
    }

    private static WirelessAdbBackend createConnectedWirelessAdb(int maxData) {
        InMemoryAdbTransport transport = new InMemoryAdbTransport(maxData);
        transport.enqueueRead(new WirelessAdbBackend.AdbFrame(
                WirelessAdbBackend.A_CNXN,
                WirelessAdbBackend.A_VERSION_SKIP_CHECKSUM,
                maxData,
                "device::test\u0000".getBytes(StandardCharsets.UTF_8),
                true));
        WirelessAdbBackend adb = new WirelessAdbBackend(() -> transport);
        WirelessAdbBackend.ConnectionConfig cfg = new WirelessAdbBackend.ConnectionConfig(
                "127.0.0.1", 41234, "smoothnya", 1000L, 1000L, maxData, false);
        adb.markPairedForEndpoint(cfg);
        assertTrue(adb.connect(cfg).isOk());
        return adb;
    }

    private static final class FakeShizukuAdapter implements ShizukuHostAdapter {
        @FunctionalInterface
        interface ShellHandler {
            ShellOutput handle(String cmd);
        }

        @FunctionalInterface
        interface TransactHandler {
            RemoteTransactResult handle(String service, String desc, int code, byte[] payload, int flags);
        }

        private volatile boolean alive;
        private volatile boolean granted;
        private final List<StateListener> listeners = new ArrayList<>();
        final AtomicInteger shellCalls = new AtomicInteger(0);
        volatile ShellHandler shellHandler = cmd -> ShellOutput.success("ok:" + cmd);
        volatile TransactHandler transactHandler = (s, d, c, p, f) -> RemoteTransactResult.success(new byte[0]);

        FakeShizukuAdapter(boolean alive, boolean granted) {
            this.alive = alive;
            this.granted = granted;
        }

        void simulateBinderDeath() {
            this.alive = false;
            for (StateListener l : new ArrayList<>(listeners)) {
                l.onShizukuStateChanged();
            }
        }

        @Override
        public boolean isBinderAlive() {
            return alive;
        }

        @Override
        public boolean isPermissionGranted() {
            return alive && granted;
        }

        @Override
        public int getServerUid() {
            return alive ? 2000 : -1;
        }

        @Override
        public ShellOutput runShellWithOutput(String cmd) {
            shellCalls.incrementAndGet();
            return shellHandler.handle(cmd);
        }

        @Override
        public RemoteTransactResult transactRemote(
                String serviceName, String interfaceDescriptor, int transactionCode, byte[] payload, int flags) {
            return transactHandler.handle(serviceName, interfaceDescriptor, transactionCode, payload, flags);
        }

        @Override
        public void addStateListener(StateListener listener) {
            listeners.add(listener);
        }

        @Override
        public void removeStateListener(StateListener listener) {
            listeners.remove(listener);
        }
    }

    private static final class InMemoryAdbTransport implements WirelessAdbBackend.AdbTransport {
        final List<WirelessAdbBackend.AdbFrame> sentFrames = new ArrayList<>();
        final Deque<WirelessAdbBackend.AdbFrame> readQueue = new ArrayDeque<>();
        final AtomicInteger okayAcksDelivered = new AtomicInteger(0);
        private final int peerMaxData;
        private volatile boolean open;
        private volatile boolean autoAckWrites;
        private volatile int ackLocalId;
        private volatile int ackRemoteId;

        InMemoryAdbTransport(int peerMaxData) {
            this.peerMaxData = peerMaxData;
        }

        void enqueueRead(WirelessAdbBackend.AdbFrame frame) {
            readQueue.addLast(frame);
        }

        void autoAckWriteStream(int localId, int remoteId) {
            this.autoAckWrites = true;
            this.ackLocalId = localId;
            this.ackRemoteId = remoteId;
        }

        @Override
        public void connect(WirelessAdbBackend.ConnectionConfig config, WirelessAdbBackend.KeyMaterial keys) {
            this.open = true;
        }

        @Override
        public void sendFrame(WirelessAdbBackend.AdbFrame frame) throws IOException {
            if (!open) {
                throw new IOException("Closed transport");
            }
            sentFrames.add(frame);
            if (autoAckWrites
                    && frame.command == WirelessAdbBackend.A_WRTE
                    && frame.arg0 == ackLocalId
                    && frame.arg1 == ackRemoteId) {
                if (frame.dataLength > peerMaxData) {
                    throw new IOException("Flow-control violation: chunk exceeds peer maxData");
                }
                okayAcksDelivered.incrementAndGet();
                readQueue.addLast(new WirelessAdbBackend.AdbFrame(
                        WirelessAdbBackend.A_OKAY, ackRemoteId, ackLocalId, null, true));
            }
        }

        @Override
        public WirelessAdbBackend.AdbFrame readFrame(int maxAllowedPayload) throws IOException {
            if (!open) {
                throw new IOException("Closed transport");
            }
            WirelessAdbBackend.AdbFrame next = readQueue.pollFirst();
            if (next == null) {
                throw new IOException("No queued ADB frame");
            }
            return next;
        }

        @Override
        public void upgradeToTls(WirelessAdbBackend.ConnectionConfig config, WirelessAdbBackend.KeyMaterial keys) {
            // No-op for unit test transport.
        }

        @Override
        public void setSoTimeout(int timeoutMs) {
            // No-op for unit test transport.
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() {
            open = false;
        }
    }

    private static final class ShellMockAdbTransport implements WirelessAdbBackend.AdbTransport {
        private final int maxData;
        private final Deque<WirelessAdbBackend.AdbFrame> queue = new ArrayDeque<>();
        private volatile boolean open;
        volatile String nextOutput = "";
        volatile int nextExitCode = 0;
        volatile boolean hangReads = false;

        ShellMockAdbTransport(int maxData) {
            this.maxData = maxData;
        }

        @Override
        public void connect(WirelessAdbBackend.ConnectionConfig config, WirelessAdbBackend.KeyMaterial keys) {
            open = true;
            queue.clear();
            queue.addLast(new WirelessAdbBackend.AdbFrame(
                    WirelessAdbBackend.A_CNXN,
                    WirelessAdbBackend.A_VERSION_SKIP_CHECKSUM,
                    maxData,
                    "device::shellmock\u0000".getBytes(StandardCharsets.UTF_8),
                    true));
        }

        @Override
        public void sendFrame(WirelessAdbBackend.AdbFrame frame) throws IOException {
            if (!open) {
                throw new IOException("Closed");
            }
            if (frame.command == WirelessAdbBackend.A_OPEN) {
                int localId = frame.arg0;
                int remoteId = 99;
                String openStr = new String(frame.payload, StandardCharsets.UTF_8);
                String sentinel = "";
                int idx = openStr.indexOf("__SNYA_EC_");
                if (idx >= 0) {
                    int end = openStr.indexOf("__:", idx);
                    if (end >= 0) {
                        sentinel = openStr.substring(idx, end + 3);
                    }
                }
                queue.addLast(new WirelessAdbBackend.AdbFrame(
                        WirelessAdbBackend.A_OKAY, remoteId, localId, null, true));
                String body = nextOutput + sentinel + nextExitCode + "\n";
                queue.addLast(new WirelessAdbBackend.AdbFrame(
                        WirelessAdbBackend.A_WRTE, remoteId, localId, body.getBytes(StandardCharsets.UTF_8), true));
                queue.addLast(new WirelessAdbBackend.AdbFrame(
                        WirelessAdbBackend.A_CLSE, remoteId, localId, null, true));
            }
        }

        @Override
        public WirelessAdbBackend.AdbFrame readFrame(int maxAllowedPayload) throws IOException {
            if (!open) {
                throw new IOException("Closed");
            }
            if (hangReads) {
                try {
                    Thread.sleep(5_000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted");
                }
            }
            WirelessAdbBackend.AdbFrame frame = queue.pollFirst();
            if (frame == null) {
                throw new IOException("Empty queue");
            }
            return frame;
        }

        @Override
        public void upgradeToTls(WirelessAdbBackend.ConnectionConfig config, WirelessAdbBackend.KeyMaterial keys) {}

        @Override
        public void setSoTimeout(int timeoutMs) {}

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() {
            open = false;
        }
    }
}
