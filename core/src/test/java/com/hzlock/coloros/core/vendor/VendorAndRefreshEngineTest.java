package com.hzlock.coloros.core.vendor;

import android.content.Context;

import com.hzlock.coloros.core.engine.DeviceCapabilities;
import com.hzlock.coloros.core.engine.ExecutionStrategy;
import com.hzlock.coloros.core.engine.FallbackEngine;
import com.hzlock.coloros.core.engine.RiskPreference;
import com.hzlock.coloros.core.engine.VerificationEngine;
import com.hzlock.coloros.core.engine.VerificationStatus;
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
import com.hzlock.coloros.core.refresh.DisplayRefreshCapability;
import com.hzlock.coloros.core.refresh.RefreshMetrics;
import com.hzlock.coloros.core.refresh.RefreshModeType;
import com.hzlock.coloros.core.refresh.RefreshRateEngine;
import com.hzlock.coloros.core.refresh.RefreshRequest;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for Milestone 5: 29 Vendor Adapters, Capability-First VendorRegistry,
 * Strict 5-Metric RefreshMetrics, and Cross-Vendor RefreshRateEngine.
 */
public class VendorAndRefreshEngineTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    /**
     * In-memory fake OS settings + telemetry + recording PermissionBackend for deterministic testing.
     */
    private static final class FakeOsHarness implements StateAccess.StateReader, StateAccess.StateWriter {
        final Map<String, String> settings = new LinkedHashMap<>();
        final List<String> writeLog = new ArrayList<>();
        final List<String> shellLog = new ArrayList<>();
        final List<String> binderLog = new ArrayList<>();
        final Map<Integer, Float> displayNominalHz = new LinkedHashMap<>();
        final Map<Integer, Float> displaySystemConfigHz = new LinkedHashMap<>();
        final Map<Integer, Float> displayPresentHz = new LinkedHashMap<>();
        final Map<String, Float> appRenderFps = new LinkedHashMap<>();

        String keyOf(String ns, String key) {
            return ns + "/" + key;
        }

        void setSetting(String ns, String key, String value) {
            settings.put(keyOf(ns, key), value);
        }

        void deleteSettingDirect(String ns, String key) {
            settings.remove(keyOf(ns, key));
        }

        String getSetting(String ns, String key) {
            return settings.get(keyOf(ns, key));
        }

        @Override
        public StateAccess.LiveState read(String scope, String namespace, String key) {
            String full = keyOf(namespace, key);
            if (!settings.containsKey(full)) {
                return StateAccess.LiveState.absent();
            }
            return StateAccess.LiveState.present(settings.get(full));
        }

        @Override
        public StateAccess.WriteResult write(String scope, String namespace, String key, String value) {
            settings.put(keyOf(namespace, key), value);
            writeLog.add("RESTORE_WRITE:" + namespace + "/" + key + "=" + value);
            return StateAccess.WriteResult.ok();
        }

        @Override
        public StateAccess.WriteResult delete(String scope, String namespace, String key) {
            settings.remove(keyOf(namespace, key));
            writeLog.add("RESTORE_DELETE:" + namespace + "/" + key);
            return StateAccess.WriteResult.ok();
        }

        RefreshRateEngine.LiveDisplayMetricsReader metricsReader() {
            return new RefreshRateEngine.LiveDisplayMetricsReader() {
                @Override
                public float readNominalModeHz(int displayId) {
                    return displayNominalHz.getOrDefault(displayId, RefreshMetrics.UNKNOWN);
                }

                @Override
                public float readSystemConfiguredHz(int displayId) {
                    return displaySystemConfigHz.getOrDefault(displayId, RefreshMetrics.UNKNOWN);
                }

                @Override
                public float readActualPresentCadenceHz(int displayId) {
                    return displayPresentHz.getOrDefault(displayId, RefreshMetrics.UNKNOWN);
                }

                @Override
                public float readAppRenderFps(String packageName) {
                    if (packageName == null) {
                        return RefreshMetrics.UNKNOWN;
                    }
                    return appRenderFps.getOrDefault(packageName, RefreshMetrics.UNKNOWN);
                }
            };
        }

        PermissionBackend fakeBackend(BackendId id, Set<BackendCapability> caps, boolean connected) {
            return new PermissionBackend() {
                @Override public BackendId getId() { return id; }
                @Override public String getDisplayName() { return id.name(); }
                @Override public String getPurposeDisclosure() { return "test"; }
                @Override public int getDefaultPriority() { return id.getDefaultPriority(); }
                @Override public BackendState probe(Context context) {
                    return connected ? BackendState.CONNECTED : BackendState.PERMISSION_DENIED;
                }
                @Override public BackendState initialize(Context context) { return probe(context); }
                @Override public boolean isConnected() { return connected; }
                @Override public BackendState getState() {
                    return connected ? BackendState.CONNECTED : BackendState.PERMISSION_DENIED;
                }
                @Override public Set<BackendCapability> getCapabilities() { return caps; }

                @Override
                public ExecResult readSetting(Context context, SettingNamespace namespace, String key) {
                    String full = keyOf(namespace.getCliName(), key);
                    if (!settings.containsKey(full)) {
                        return ExecResult.settingAbsent(id, 1L);
                    }
                    return ExecResult.settingFound(id, settings.get(full), 1L);
                }

                @Override
                public ExecResult writeSetting(Context context, SettingNamespace namespace, String key, String value) {
                    settings.put(keyOf(namespace.getCliName(), key), value);
                    writeLog.add(namespace.getCliName() + "/" + key + "=" + value);
                    return ExecResult.success(id, value, 1L);
                }

                @Override
                public ExecResult deleteSetting(Context context, SettingNamespace namespace, String key) {
                    settings.remove(keyOf(namespace.getCliName(), key));
                    writeLog.add("DELETE:" + namespace.getCliName() + "/" + key);
                    return ExecResult.success(id, "1", 1L);
                }

                @Override
                public ExecResult executeShell(String command, long timeoutMs) {
                    shellLog.add(command);
                    return ExecResult.success(id, "ok", 2L);
                }

                @Override
                public ExecResult transactBinder(String serviceName, String descriptor, int txCode, byte[] payload, long timeoutMs) {
                    binderLog.add(serviceName + ":tx=" + txCode);
                    return ExecResult.binderSuccess(id, new byte[0], 2L);
                }

                @Override public void release() {}
                @Override public String getLastError() { return null; }
                @Override
                public BackendReport buildReport() {
                    return new BackendReport(
                            id, id.name(), getState(), id.getDefaultPriority(), connected, true,
                            caps, "test", null, 0L, false);
                }
            };
        }
    }

    private RefreshRateEngine buildEngine(
            FakeOsHarness harness,
            VendorRegistry registry,
            BackendManager backendManager,
            AtomicLong clockMs) throws Exception {
        File snapFile = new File(tempFolder.newFolder(), "refresh_snapshots.json");
        StateAccess.Clock clock = clockMs::get;
        SnapshotManager snapshotManager = new SnapshotManager(new FileSnapshotStore(snapFile), harness, clock);
        RecoveryManager recoveryManager = new RecoveryManager(snapshotManager, harness, harness);
        VerificationEngine verificationEngine = new VerificationEngine();
        FallbackEngine fallbackEngine = new FallbackEngine(
                snapshotManager,
                recoveryManager,
                verificationEngine,
                FallbackEngine.Policy.builder()
                        .maxRetriesPerStrategy(0)
                        .failureCacheTtlMs(0L)
                        .circuitBreakerThreshold(10)
                        .build(),
                clock,
                FallbackEngine.NOOP_SLEEPER,
                FallbackEngine.DEFAULT_MONITOR);
        return new RefreshRateEngine(
                registry,
                backendManager,
                fallbackEngine,
                snapshotManager,
                recoveryManager,
                harness,
                harness,
                harness.metricsReader(),
                clock,
                null);
    }

    // -------------------------------------------------------------------------
    // 1. All 29 Vendor Adapters Registered
    // -------------------------------------------------------------------------

    @Test
    public void all29VendorIdsAreRegisteredWithHonestMetadata() {
        assertEquals(29, VendorId.values().length);

        VendorRegistry registry = new VendorRegistry();
        assertEquals(29, registry.size());
        assertEquals(29, registry.getRegisteredVendorIds().size());

        for (VendorId id : VendorId.values()) {
            VendorAdapter adapter = registry.getAdapter(id);
            assertNotNull("Missing adapter for " + id, adapter);
            assertEquals(id, adapter.getVendorId());
            assertNotNull(adapter.getDisplayName());
            assertFalse(adapter.getDisplayName().isEmpty());
            assertNotNull(adapter.getVerificationStatus());
            assertNotNull(adapter.getKnownCaveats());
            assertFalse("Adapter caveats must be populated for " + id, adapter.getKnownCaveats().isEmpty());
        }

        assertEquals(VerificationStatus.VERIFIED, registry.getAdapter(VendorId.OPPO_COLOROS).getVerificationStatus());
        assertEquals(VerificationStatus.THEORETICAL, registry.getAdapter(VendorId.SAMSUNG_ONE_UI).getVerificationStatus());
        assertEquals(VerificationStatus.THEORETICAL, registry.getAdapter(VendorId.XIAOMI_HYPEROS).getVerificationStatus());
        assertEquals(VerificationStatus.THEORETICAL, registry.getAdapter(VendorId.POCO).getVerificationStatus());
        assertEquals(VerificationStatus.THEORETICAL, registry.getAdapter(VendorId.VIVO_ORIGINOS).getVerificationStatus());
        assertEquals(VerificationStatus.UNTESTED, registry.getAdapter(VendorId.LENOVO_ZUI).getVerificationStatus());
    }

    // -------------------------------------------------------------------------
    // 2. Multi-Signal Matching Across Key OEMs + HarmonyOS NEXT Rejection
    // -------------------------------------------------------------------------

    @Test
    public void multiSignalVendorMatchingResolvesExpectedAdaptersAndRejectsHarmonyOsNext() {
        VendorRegistry registry = new VendorRegistry();

        // 1. OPPO Find N6 (PLP120, ColorOS 17) -> OPPO_COLOROS
        DeviceIdentity findN6 = DeviceIdentity.builder()
                .manufacturer("OPPO")
                .brand("OPPO")
                .model("PLP120")
                .device("OP5D0BL1")
                .sdkInt(37)
                .romProperty(DeviceIdentity.PROP_OPLUS_ROM, "V17.0.1")
                .addService("oplusscreenmode", "com.oplus.screenmode.IOplusScreenMode")
                .addService("oplus_vrr_service", "com.oplus.vrr.IOplusVrrService")
                .build();
        VendorRegistry.VendorResolution findN6Res = registry.resolve(findN6);
        assertFalse(findN6Res.isUnsupported());
        assertEquals(VendorId.OPPO_COLOROS, findN6Res.getVendorId());
        assertEquals(VerificationStatus.VERIFIED, findN6Res.getVerificationStatus());
        assertTrue(findN6Res.getMatchScore() >= 90);

        // 2. POCO -> POCO (explicitly supported, never missed like upstream akihz)
        DeviceIdentity pocoF6 = DeviceIdentity.builder()
                .manufacturer("Xiaomi")
                .brand("POCO")
                .model("24069PC21G")
                .sdkInt(35)
                .romProperty(DeviceIdentity.PROP_HYPEROS_NAME, "OS2.0.2.0")
                .addService("display", "android.hardware.display.IDisplayManager")
                .build();
        VendorRegistry.VendorResolution pocoRes = registry.resolve(pocoF6);
        assertEquals(VendorId.POCO, pocoRes.getVendorId());
        assertEquals(XiaomiVendorAdapter.KEY_MIUI_REFRESH_RATE, XiaomiVendorAdapter.resolvePrimarySecureKey(pocoF6));

        // 3. Xiaomi HyperOS 2 -> XIAOMI_HYPEROS routing to miui_refresh_rate
        DeviceIdentity xiaomi15 = DeviceIdentity.builder()
                .manufacturer("Xiaomi")
                .brand("Xiaomi")
                .model("24129PN74C")
                .sdkInt(35)
                .romProperty(DeviceIdentity.PROP_HYPEROS_NAME, "OS2.0.10.0")
                .addService("display", "android.hardware.display.IDisplayManager")
                .build();
        VendorRegistry.VendorResolution hyper2Res = registry.resolve(xiaomi15);
        assertEquals(VendorId.XIAOMI_HYPEROS, hyper2Res.getVendorId());
        assertEquals(XiaomiVendorAdapter.KEY_MIUI_REFRESH_RATE, XiaomiVendorAdapter.resolvePrimarySecureKey(xiaomi15));

        // HyperOS 1 routes to user_refresh_rate
        DeviceIdentity xiaomiHyper1 = DeviceIdentity.builder()
                .manufacturer("Xiaomi")
                .brand("Xiaomi")
                .sdkInt(34)
                .romProperty(DeviceIdentity.PROP_HYPEROS_NAME, "OS1.0.8.0")
                .build();
        assertEquals(XiaomiVendorAdapter.KEY_USER_REFRESH_RATE, XiaomiVendorAdapter.resolvePrimarySecureKey(xiaomiHyper1));

        // 4. Samsung One UI -> SAMSUNG_ONE_UI
        DeviceIdentity galaxyS24 = DeviceIdentity.builder()
                .manufacturer("samsung")
                .brand("samsung")
                .model("SM-S928B")
                .sdkInt(35)
                .romProperty(DeviceIdentity.PROP_ONEUI_VERSION, "70000")
                .addService("display", "android.hardware.display.IDisplayManager")
                .build();
        assertEquals(VendorId.SAMSUNG_ONE_UI, registry.resolve(galaxyS24).getVendorId());

        // 5. vivo OriginOS -> VIVO_ORIGINOS
        DeviceIdentity vivoX200 = DeviceIdentity.builder()
                .manufacturer("vivo")
                .brand("vivo")
                .model("V2405A")
                .sdkInt(35)
                .romProperty(DeviceIdentity.PROP_VIVO_OS_NAME, "OriginOS 5")
                .addService("rms", "com.vivo.rms.IRms")
                .build();
        assertEquals(VendorId.VIVO_ORIGINOS, registry.resolve(vivoX200).getVendorId());

        // 6. HarmonyOS NEXT -> EXPLICITLY REJECTED as UNSUPPORTED
        DeviceIdentity harmonyNext = DeviceIdentity.builder()
                .manufacturer("HUAWEI")
                .brand("HUAWEI")
                .model("Mate 70 Pro")
                .sdkInt(35)
                .romProperty(DeviceIdentity.PROP_HARMONY_NEXT, "5.0.0.115")
                .romProperty(DeviceIdentity.PROP_HARMONY_PLATFORM, "5.0.0")
                .build();
        VendorRegistry.VendorResolution nextRes = registry.resolve(harmonyNext);
        assertTrue(nextRes.isUnsupported());
        assertEquals(VerificationStatus.UNSUPPORTED, nextRes.getVerificationStatus());
        assertNull(nextRes.getAdapter());
        assertTrue(nextRes.getReason().contains("HarmonyOS NEXT"));
    }

    @Test
    public void oplusRejectsPreMergeOxygenOs11AndRealmeGoFromOplusBinderPaths() {
        VendorRegistry registry = new VendorRegistry();
        BackendManager bm = new BackendManager();

        DeviceIdentity oos11 = DeviceIdentity.builder()
                .manufacturer("OnePlus")
                .brand("OnePlus")
                .model("IN2023")
                .sdkInt(30)
                .romProperty(DeviceIdentity.PROP_OXYGEN_VERSION, "11.0.9.9")
                .addService("display", "android.hardware.display.IDisplayManager")
                .build();
        VendorRegistry.VendorResolution oosRes = registry.resolve(oos11);
        assertEquals(VendorId.ONEPLUS_OXYGENOS, oosRes.getVendorId());
        OplusVendorAdapter oosAdapter = (OplusVendorAdapter) oosRes.getAdapter();
        assertFalse(oosAdapter.isOplusBinderPathAllowed(oos11));
        List<ExecutionStrategy> oosStrategies = oosAdapter.buildRefreshStrategies(
                oos11, RefreshRequest.fixedGlobal(120f, true), bm);
        for (ExecutionStrategy s : oosStrategies) {
            assertFalse("Pre-merge OxygenOS 11 must not receive Oplus Binder strategy: " + s.id(),
                    "oplusscreenmode".equals(s.requiredServiceName())
                            || "opposcreenmode".equals(s.requiredServiceName()));
        }

        DeviceIdentity realmeGo = DeviceIdentity.builder()
                .manufacturer("realme")
                .brand("realme")
                .model("RMX3511")
                .sdkInt(31)
                .romProperty(DeviceIdentity.PROP_REALME_UI, "realme UI R Edition")
                .build();
        OplusVendorAdapter ruiAdapter = (OplusVendorAdapter) registry.getAdapter(VendorId.REALME_UI);
        assertFalse(ruiAdapter.isOplusBinderPathAllowed(realmeGo));
        List<ExecutionStrategy> ruiStrategies = ruiAdapter.buildRefreshStrategies(
                realmeGo, RefreshRequest.fixedGlobal(90f, false), bm);
        for (ExecutionStrategy s : ruiStrategies) {
            assertNull("Stripped realme UI Go/S/T/R must not target Oplus Binder services", s.requiredServiceName());
        }
    }

    // -------------------------------------------------------------------------
    // 3. Strict 5-Metric Separation in RefreshMetrics
    // -------------------------------------------------------------------------

    @Test
    public void refreshMetricsStrictlySeparatesFiveMetricsAndNeverConflatesDisplayHzWithAppFps() {
        RefreshMetrics metrics = RefreshMetrics.builder()
                .displayId(0)
                .requestedHz(120f)
                .systemConfiguredHz(120f)
                .nominalModeHz(120f)
                .actualPresentCadenceHz(RefreshMetrics.UNKNOWN)
                .appRenderFps(RefreshMetrics.UNKNOWN)
                .timestampMs(1_000L)
                .build();

        assertEquals(120f, metrics.getRequestedHz(), 0.001f);
        assertEquals(120f, metrics.getSystemConfiguredHz(), 0.001f);
        assertEquals(120f, metrics.getNominalModeHz(), 0.001f);
        assertEquals(RefreshMetrics.UNKNOWN, metrics.getActualPresentCadenceHz(), 0.001f);
        assertEquals(RefreshMetrics.UNKNOWN, metrics.getAppRenderFps(), 0.001f);

        assertEquals("120 Hz", RefreshMetrics.formatHzOrUnknown(metrics.getNominalModeHz()));
        assertEquals("Unknown", RefreshMetrics.formatHzOrUnknown(metrics.getActualPresentCadenceHz()));
        assertEquals("Unknown", RefreshMetrics.formatFpsOrUnknown(metrics.getAppRenderFps()));
        assertEquals("Unknown", RefreshMetrics.formatHzOrUnknown(Float.NaN));
        assertEquals("Unknown", RefreshMetrics.formatHzOrUnknown(0f));
        assertEquals("Unknown", RefreshMetrics.formatHzOrUnknown(-60f));
        assertEquals("59.9 Hz", RefreshMetrics.formatHzOrUnknown(59.9f));

        // Distinct values across all 5 channels remain completely independent
        RefreshMetrics distinct = new RefreshMetrics(0, 120f, 120f, 120f, 89.5f, 45.2f, 2_000L);
        assertEquals(120f, distinct.getNominalModeHz(), 0.001f);
        assertEquals(89.5f, distinct.getActualPresentCadenceHz(), 0.001f);
        assertEquals(45.2f, distinct.getAppRenderFps(), 0.001f);
    }

    // -------------------------------------------------------------------------
    // 4. Rejecting Unverified Oplus norm70_null:ok Without Physical Display Hz
    // -------------------------------------------------------------------------

    @Test
    public void refreshEngineRejectsUnverifiedNorm70NullOkAndFallsBackToVerifiedStrategy() throws Exception {
        FakeOsHarness harness = new FakeOsHarness();
        // Display starts stuck at 60 Hz when norm70_null returns ok!
        harness.displayNominalHz.put(0, 60f);

        List<LegacyOplusHostBridge.OplusPath> invokedPaths = new ArrayList<>();
        LegacyOplusHostBridge bridge = new LegacyOplusHostBridge() {
            @Override public boolean isOplusScreenModeAvailable() { return true; }
            @Override public boolean hasVrrService() { return true; }

            @Override
            public BridgeOutcome invokePath(OplusPath path, int displayId, float targetHz, boolean strongLock, boolean disableAdfr) {
                invokedPaths.add(path);
                if (path == OplusPath.NORM70_NULL) {
                    // Binder returns "norm70_null:ok", but physical display stays at 60 Hz!
                    harness.displayNominalHz.put(displayId, 60f);
                    return BridgeOutcome.ok("norm70_null:ok", "norm70_null:ok", 4L);
                }
                if (path == OplusPath.PS140_NULL) {
                    // Strong 140 actually transitions physical Display.Mode to 120 Hz!
                    harness.displayNominalHz.put(displayId, targetHz);
                    return BridgeOutcome.ok("ps140_null", "locked_120", 6L);
                }
                return BridgeOutcome.failed(path.getTag(), "not_supported", 2L);
            }

            @Override
            public BridgeOutcome releaseAllOplusLocks(int displayId) {
                harness.displayNominalHz.put(displayId, 60f);
                return BridgeOutcome.ok("auto", "released", 2L);
            }
        };

        VendorRegistry registry = new VendorRegistry(bridge);
        BackendManager bm = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                new ReadOnlyBackend()));
        AtomicLong clock = new AtomicLong(10_000L);
        RefreshRateEngine engine = buildEngine(harness, registry, bm, clock);

        DeviceIdentity findN6 = DeviceIdentity.builder()
                .manufacturer("OPPO")
                .brand("OPPO")
                .model("PLP120")
                .sdkInt(37)
                .romProperty(DeviceIdentity.PROP_OPLUS_ROM, "V17.0.1")
                .addService("oplusscreenmode", "com.oplus.screenmode.IOplusScreenMode")
                .addDisplayMode(new DeviceCapabilities.DisplayModeInfo(0, 1, 2248, 2480, 60f))
                .addDisplayMode(new DeviceCapabilities.DisplayModeInfo(0, 2, 2248, 2480, 120f))
                .build();

        // strongLock=false ranks norm70_null first -> MUST be rejected by VerificationEngine -> fallback to ps140_null!
        RefreshRequest req = RefreshRequest.builder()
                .displayId(0)
                .targetHz(120f)
                .modeType(RefreshModeType.FIXED)
                .strongLock(false)
                .build();

        RefreshRateEngine.RefreshApplyOutcome outcome = engine.apply(findN6, req, RiskPreference.BALANCED);
        assertTrue(outcome.isSucceeded());
        assertEquals(VendorId.OPPO_COLOROS, outcome.getVendorId());
        assertEquals("oplus_ps140_null", outcome.getActiveStrategyId());
        assertTrue("Engine must record downgrade after norm70_null:ok rejection", outcome.isDowngraded());
        assertTrue("norm70_null must have been attempted first", invokedPaths.get(0) == LegacyOplusHostBridge.OplusPath.NORM70_NULL);
        assertTrue(
                "Downgrade reasons must document norm70_null rejection",
                outcome.getDowngradeReasons().stream().anyMatch(r -> r.contains("oplus_norm70_null") && r.contains("verify_failed")));
        assertEquals(120f, outcome.getMetrics().getNominalModeHz(), 0.01f);
        assertEquals(RefreshMetrics.UNKNOWN, outcome.getMetrics().getAppRenderFps(), 0.01f);
    }

    // -------------------------------------------------------------------------
    // 5. Xiaomi HyperOS 2 Writes miui_refresh_rate + Dual-Key Snapshot
    // -------------------------------------------------------------------------

    @Test
    public void xiaomiHyperOs2WritesMiuiRefreshRateWithDualKeySnapshot() throws Exception {
        FakeOsHarness harness = new FakeOsHarness();
        harness.setSetting("secure", "miui_refresh_rate", "60");
        harness.setSetting("secure", "user_refresh_rate", "60");
        harness.displayNominalHz.put(0, 120f);

        PermissionBackend secureBackend = harness.fakeBackend(
                BackendId.SECURE_SETTINGS,
                EnumSet.of(
                        BackendCapability.READ_SETTINGS,
                        BackendCapability.WRITE_SYSTEM_SETTINGS,
                        BackendCapability.WRITE_SECURE_SETTINGS),
                true);
        BackendManager bm = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                secureBackend,
                new ReadOnlyBackend()));

        RefreshRateEngine engine = buildEngine(harness, new VendorRegistry(), bm, new AtomicLong(20_000L));
        DeviceIdentity xiaomiHyper2 = DeviceIdentity.builder()
                .manufacturer("Xiaomi")
                .brand("Xiaomi")
                .model("24129PN74C")
                .sdkInt(35)
                .romProperty(DeviceIdentity.PROP_HYPEROS_NAME, "OS2.0.5.0")
                .addService("display", "android.hardware.display.IDisplayManager")
                .build();

        RefreshRateEngine.RefreshApplyOutcome outcome = engine.apply(
                xiaomiHyper2, RefreshRequest.fixedGlobal(120f, false), RiskPreference.BALANCED);

        assertTrue(outcome.isSucceeded());
        assertEquals(VendorId.XIAOMI_HYPEROS, outcome.getVendorId());
        assertEquals("xiaomi_secure_miui_refresh_rate", outcome.getActiveStrategyId());
        assertEquals("120", harness.getSetting("secure", "miui_refresh_rate"));
        assertTrue(harness.writeLog.contains("secure/miui_refresh_rate=120"));
    }

    // -------------------------------------------------------------------------
    // 6. AOSP Safe Write Sequence (min=0.0 -> peak -> min) & Lenovo ZUI Safety
    // -------------------------------------------------------------------------

    @Test
    public void aospSafeWriteSequenceFollowsMinZeroThenPeakThenMinAndAvoidsLenovoBug() throws Exception {
        FakeOsHarness harness = new FakeOsHarness();
        harness.setSetting("system", "min_refresh_rate", "60.0");
        harness.setSetting("system", "peak_refresh_rate", "60.0");
        harness.displayNominalHz.put(0, 120f);

        PermissionBackend writeSettings = harness.fakeBackend(
                BackendId.WRITE_SETTINGS,
                EnumSet.of(BackendCapability.READ_SETTINGS, BackendCapability.WRITE_SYSTEM_SETTINGS),
                true);
        BackendManager bm = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                writeSettings,
                new ReadOnlyBackend()));

        RefreshRateEngine engine = buildEngine(harness, new VendorRegistry(), bm, new AtomicLong(30_000L));
        DeviceIdentity pixel = DeviceIdentity.builder()
                .manufacturer("Google")
                .brand("google")
                .model("Pixel 9 Pro")
                .sdkInt(35)
                .addService("display", "android.hardware.display.IDisplayManager")
                .build();

        RefreshRateEngine.RefreshApplyOutcome outcome = engine.apply(
                pixel, RefreshRequest.fixedGlobal(120f, false), RiskPreference.BALANCED);

        assertTrue(outcome.isSucceeded());
        assertEquals(VendorId.GOOGLE_PIXEL, outcome.getVendorId());
        assertEquals(
                Arrays.asList(
                        "system/min_refresh_rate=0.0",
                        "system/peak_refresh_rate=120.0",
                        "system/min_refresh_rate=120.0"),
                harness.writeLog);

        // Lenovo ZUI must NEVER write secure/refresh_rate_mode (Adaptive-Hz Issue #36)
        harness.writeLog.clear();
        DeviceIdentity lenovoZui = DeviceIdentity.builder()
                .manufacturer("Lenovo")
                .brand("Lenovo")
                .model("TB371FC")
                .sdkInt(35)
                .romProperty(DeviceIdentity.PROP_ZUI_VERSION, "16.0.100")
                .addService("display", "android.hardware.display.IDisplayManager")
                .build();
        RefreshRateEngine.RefreshApplyOutcome zuiOutcome = engine.apply(
                lenovoZui, RefreshRequest.fixedGlobal(120f, false), RiskPreference.EXPERIMENTAL);
        assertTrue(zuiOutcome.isSucceeded());
        assertEquals(VendorId.LENOVO_ZUI, zuiOutcome.getVendorId());
        for (String write : harness.writeLog) {
            assertFalse("Lenovo ZUI must never touch secure/refresh_rate_mode: " + write,
                    write.contains("refresh_rate_mode"));
        }
    }

    // -------------------------------------------------------------------------
    // 7. External System-Override Detection, Multi-Display Isolation & Restore
    // -------------------------------------------------------------------------

    @Test
    public void detectsExternalSystemOverrideAndPreservesMultiDisplayIsolation() throws Exception {
        FakeOsHarness harness = new FakeOsHarness();
        harness.setSetting("system", "min_refresh_rate", "60.0");
        harness.setSetting("system", "peak_refresh_rate", "60.0");
        harness.displayNominalHz.put(0, 120f);
        harness.displayNominalHz.put(1, 90f);

        PermissionBackend writeSettings = harness.fakeBackend(
                BackendId.WRITE_SETTINGS,
                EnumSet.of(BackendCapability.READ_SETTINGS, BackendCapability.WRITE_SYSTEM_SETTINGS),
                true);
        BackendManager bm = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                writeSettings,
                new ReadOnlyBackend()));

        RefreshRateEngine engine = buildEngine(harness, new VendorRegistry(), bm, new AtomicLong(40_000L));
        DeviceIdentity pixel = DeviceIdentity.builder()
                .manufacturer("Google")
                .brand("google")
                .model("Pixel Fold")
                .sdkInt(35)
                .addService("display", "android.hardware.display.IDisplayManager")
                .build();

        assertTrue(engine.apply(pixel, RefreshRequest.builder().displayId(0).targetHz(120f).build(),
                RiskPreference.BALANCED).isSucceeded());
        assertTrue(engine.apply(pixel, RefreshRequest.builder().displayId(1).targetHz(90f).build(),
                RiskPreference.BALANCED).isSucceeded());

        // Steady state on display 0: no external override
        harness.setSetting("system", "min_refresh_rate", "120.0");
        harness.setSetting("system", "peak_refresh_rate", "120.0");
        assertFalse(engine.detectExternalOverride(0).isOverridden());

        // OS / thermal / user drops display 0 down to 60 Hz and edits peak_refresh_rate to 60.0
        harness.displayNominalHz.put(0, 60f);
        harness.setSetting("system", "peak_refresh_rate", "60.0");

        RefreshRateEngine.ExternalOverrideReport overrideReport = engine.detectExternalOverride(0);
        assertTrue(overrideReport.isOverridden());
        assertEquals(0, overrideReport.getDisplayId());
        assertEquals(120f, overrideReport.getExpectedHz(), 0.01f);
        assertEquals(60f, overrideReport.getObservedNominalHz(), 0.01f);
        assertFalse(overrideReport.getConflictingKeys().isEmpty());

        // Restoring display 0 leaves display 1 active session intact
        RecoveryReport restoreReport = engine.restoreDisplay(0, RecoveryTrigger.USER_ONE_TAP_RESTORE, true);
        assertTrue(restoreReport.isFullyClean());
        assertNull(engine.getActiveSession(0));
        assertNotNull(engine.getActiveSession(1));
    }

    // -------------------------------------------------------------------------
    // 8. Vivo rms Capability Gate & API-30+ Surface.setFrameRate Guard
    // -------------------------------------------------------------------------

    @Test
    public void vivoRmsOnlyEmittedWhenServicePresentAndSurfaceSetFrameRateGuardedBelowApi30() {
        VendorRegistry registry = new VendorRegistry();
        BackendManager bm = new BackendManager();
        VendorAdapter vivoAdapter = registry.getAdapter(VendorId.VIVO_ORIGINOS);

        DeviceIdentity vivoWithoutRms = DeviceIdentity.builder()
                .manufacturer("vivo")
                .brand("vivo")
                .sdkInt(34)
                .romProperty(DeviceIdentity.PROP_VIVO_OS_NAME, "OriginOS 4")
                .build();
        List<ExecutionStrategy> noRmsStrategies = vivoAdapter.buildRefreshStrategies(
                vivoWithoutRms, RefreshRequest.fixedGlobal(120f, true), bm);
        assertTrue(noRmsStrategies.stream().noneMatch(s -> "vivo_rms_binder_fix_rate".equals(s.id())));

        DeviceIdentity vivoWithRms = DeviceIdentity.builder()
                .manufacturer("vivo")
                .brand("vivo")
                .sdkInt(34)
                .romProperty(DeviceIdentity.PROP_VIVO_OS_NAME, "OriginOS 4")
                .addService("rms", "com.vivo.rms.IRms")
                .build();
        List<ExecutionStrategy> withRmsStrategies = vivoAdapter.buildRefreshStrategies(
                vivoWithRms, RefreshRequest.fixedGlobal(120f, true), bm);
        assertTrue(withRmsStrategies.stream().anyMatch(s -> "vivo_rms_binder_fix_rate".equals(s.id())));

        // API 28-29 guard for Surface.setFrameRate
        assertFalse(RefreshRateEngine.applySurfaceFrameRate(null, 120f, 0, 0, 29));

        // DisplayMode lookup helper
        List<DeviceCapabilities.DisplayModeInfo> modes = Arrays.asList(
                new DeviceCapabilities.DisplayModeInfo(0, 1, 1440, 3168, 60f),
                new DeviceCapabilities.DisplayModeInfo(0, 2, 1440, 3168, 120f),
                new DeviceCapabilities.DisplayModeInfo(1, 3, 1080, 2400, 120f));
        assertEquals(2, RefreshRateEngine.findBestDisplayModeId(modes, 0, 1440, 3168, 120f));
        assertEquals(3, RefreshRateEngine.findBestDisplayModeId(modes, 1, 1080, 2400, 120f));
    }

    // -------------------------------------------------------------------------
    // 9. Samsung Enum Mapping, ColorOS 16 UID-2000 Experimental, HarmonyOS NEXT
    // -------------------------------------------------------------------------

    @Test
    public void samsungWritesEnumModesNeverLiteralHzAndColorOs16PeakRateOneRequiresPrivilegedBackend() throws Exception {
        FakeOsHarness harness = new FakeOsHarness();
        harness.setSetting("secure", "refresh_rate_mode", "1");
        harness.setSetting("system", "min_refresh_rate", "60.0");
        harness.setSetting("system", "peak_refresh_rate", "60.0");
        harness.displayNominalHz.put(0, 120f);

        PermissionBackend secureBackend = harness.fakeBackend(
                BackendId.SECURE_SETTINGS,
                EnumSet.of(
                        BackendCapability.READ_SETTINGS,
                        BackendCapability.WRITE_SYSTEM_SETTINGS,
                        BackendCapability.WRITE_SECURE_SETTINGS),
                true);
        BackendManager bm = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                secureBackend,
                new ReadOnlyBackend()));

        RefreshRateEngine engine = buildEngine(harness, new VendorRegistry(), bm, new AtomicLong(50_000L));
        DeviceIdentity samsung = DeviceIdentity.builder()
                .manufacturer("samsung")
                .brand("samsung")
                .model("SM-S928B")
                .sdkInt(35)
                .romProperty(DeviceIdentity.PROP_ONEUI_VERSION, "70000")
                .addService("display", "android.hardware.display.IDisplayManager")
                .build();

        RefreshRateEngine.RefreshApplyOutcome samOutcome = engine.apply(
                samsung, RefreshRequest.fixedGlobal(120f, false), RiskPreference.BALANCED);
        assertTrue(samOutcome.isSucceeded());
        assertEquals(VendorId.SAMSUNG_ONE_UI, samOutcome.getVendorId());
        assertEquals("2", harness.getSetting("secure", "refresh_rate_mode")); // High enum=2, NEVER "120"!
        assertEquals("0", SamsungOneUiAdapter.mapRefreshRateModeEnum(RefreshRequest.fixedGlobal(60f, false)));
        assertEquals("1", SamsungOneUiAdapter.mapRefreshRateModeEnum(RefreshRequest.autoSystem(0)));

        // HarmonyOS NEXT rejected directly through RefreshRateEngine.apply()
        DeviceIdentity harmonyNext = DeviceIdentity.builder()
                .manufacturer("HUAWEI")
                .brand("HUAWEI")
                .sdkInt(35)
                .romProperty(DeviceIdentity.PROP_HARMONY_NEXT, "5.0.0")
                .build();
        RefreshRateEngine.RefreshApplyOutcome nextOutcome = engine.apply(
                harmonyNext, RefreshRequest.fixedGlobal(120f, true), RiskPreference.BALANCED);
        assertFalse(nextOutcome.isSucceeded());
        assertEquals(VerificationStatus.UNSUPPORTED, nextOutcome.getVerificationStatus());

        // ColorOS 16 UID-2000 peak_refresh_rate=1 behind Shizuku + VerificationEngine
        FakeOsHarness cos16Harness = new FakeOsHarness();
        cos16Harness.setSetting("system", "peak_refresh_rate", "120.0");
        cos16Harness.displayNominalHz.put(0, 120f);
        PermissionBackend shizuku = cos16Harness.fakeBackend(
                BackendId.SHIZUKU,
                EnumSet.of(
                        BackendCapability.SHELL_EXEC,
                        BackendCapability.READ_SETTINGS,
                        BackendCapability.WRITE_SYSTEM_SETTINGS,
                        BackendCapability.WRITE_SECURE_SETTINGS),
                true);
        BackendManager shizukuBm = new BackendManager(Arrays.asList(
                new NormalSdkBackend(),
                shizuku,
                new ReadOnlyBackend()));
        RefreshRateEngine cos16Engine = buildEngine(
                cos16Harness, new VendorRegistry(LegacyOplusHostBridge.UNAVAILABLE), shizukuBm, new AtomicLong(60_000L));
        DeviceIdentity findX8Cos16 = DeviceIdentity.builder()
                .manufacturer("OPPO")
                .brand("OPPO")
                .model("PHY110")
                .sdkInt(36)
                .romProperty(DeviceIdentity.PROP_OPLUS_ROM, "V16.0.0")
                .build();
        RefreshRateEngine.RefreshApplyOutcome cos16Outcome = cos16Engine.apply(
                findX8Cos16, RefreshRequest.fixedGlobal(120f, true), RiskPreference.EXPERIMENTAL);
        assertTrue(cos16Outcome.isSucceeded());
        assertEquals("oplus_coloros16_peak_refresh_rate_1", cos16Outcome.getActiveStrategyId());
        assertEquals("1", cos16Harness.getSetting("system", "peak_refresh_rate"));
    }
}
