package com.hzlock.coloros;

import com.hzlock.coloros.core.compatdb.CompatDatabase;
import com.hzlock.coloros.core.compatdb.CompatDbSignatureVerifier;
import com.hzlock.coloros.core.engine.DeviceCapabilities;
import com.hzlock.coloros.core.engine.VerificationStatus;
import com.hzlock.coloros.core.framegen.FrameGenConfig;
import com.hzlock.coloros.core.framegen.FrameGenState;
import com.hzlock.coloros.core.framegen.FrameGenerationEngine;
import com.hzlock.coloros.core.governor.GovernorPolicy;
import com.hzlock.coloros.core.governor.GovernorTier;
import com.hzlock.coloros.core.governor.PerformanceGovernor;
import com.hzlock.coloros.core.permission.BackendId;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.permission.BackendReport;
import com.hzlock.coloros.core.permission.BackendState;
import com.hzlock.coloros.core.recovery.FileSnapshotStore;
import com.hzlock.coloros.core.recovery.SnapshotValue;
import com.hzlock.coloros.core.recovery.StateAccess;
import com.hzlock.coloros.core.resolution.ResolutionEngine;
import com.hzlock.coloros.core.resolution.ResolutionPlan;
import com.hzlock.coloros.core.resolution.ResolutionRequest;
import com.hzlock.coloros.core.resolution.ResolutionTier;
import com.hzlock.coloros.core.resolution.WmConfirmSession;
import com.hzlock.coloros.core.superres.SrAlgorithm;
import com.hzlock.coloros.core.superres.SrConfig;
import com.hzlock.coloros.core.superres.SrPresentationMode;
import com.hzlock.coloros.core.superres.SrState;
import com.hzlock.coloros.core.superres.SuperResolutionEngine;
import com.hzlock.coloros.core.vendor.DeviceIdentity;
import com.hzlock.coloros.core.vendor.VendorId;
import com.hzlock.coloros.core.vendor.VendorRegistry;
import com.hzlock.coloros.ui.BrightnessLockController;
import com.hzlock.coloros.ui.DeviceCompatActivity;
import com.hzlock.coloros.ui.FpsChartView;
import com.hzlock.coloros.ui.FpsOverlayService;
import com.hzlock.coloros.ui.FpsSessionStore;
import com.hzlock.coloros.ui.HyperUiKit;
import com.hzlock.coloros.ui.MediaProjectionCaptureService;
import com.hzlock.coloros.ui.PlatformRuntime;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileInputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.*;

/**
 * End-to-end JUnit 4 integration test suite verifying SmoothNya v2.0.0 {@link PlatformRuntime}
 * wiring, preset truthfulness, 8-backend permission manager, 29-vendor registry, signed
 * {@code compat_db_v1.json} matching, One-Tap Restore & Emergency Stop safety rollbacks,
 * and complete preservation of v1.4.4 legacy classes.
 */
public class PlatformIntegrationTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private static final class MapStateBackend implements StateAccess.StateReader, StateAccess.StateWriter {
        final Map<String, String> values = new LinkedHashMap<>();

        private String keyOf(String scope, String ns, String key) {
            return scope + "|" + ns + "|" + key;
        }

        void putRaw(String scope, String ns, String key, String value) {
            values.put(keyOf(scope, ns, key), value);
        }

        String getRaw(String scope, String ns, String key) {
            return values.get(keyOf(scope, ns, key));
        }

        @Override
        public StateAccess.LiveState read(String scope, String namespace, String key) {
            String k = keyOf(scope, namespace, key);
            return values.containsKey(k)
                    ? StateAccess.LiveState.present(values.get(k))
                    : StateAccess.LiveState.absent();
        }

        @Override
        public StateAccess.WriteResult write(String scope, String namespace, String key, String value) {
            values.put(keyOf(scope, namespace, key), value);
            return StateAccess.WriteResult.ok();
        }

        @Override
        public StateAccess.WriteResult delete(String scope, String namespace, String key) {
            values.remove(keyOf(scope, namespace, key));
            return StateAccess.WriteResult.ok();
        }
    }

    private PlatformRuntime createRuntime(MapStateBackend state, CompatDatabase db) throws Exception {
        File snapFile = new File(tempFolder.newFolder(), PlatformRuntime.SNAPSHOT_FILE_NAME);
        BackendManager bm = new BackendManager();
        VendorRegistry vr = new VendorRegistry();
        SuperResolutionEngine sr = SuperResolutionEngine.builder().build();
        FrameGenerationEngine fg = FrameGenerationEngine.builder().initialDisplayHz(120.0).build();
        PerformanceGovernor gov = new PerformanceGovernor(GovernorPolicy.defaults());
        return PlatformRuntime.createForTest(
                bm,
                vr,
                new FileSnapshotStore(snapFile),
                state,
                state,
                db,
                null,
                displayId -> 120.0f,
                sr,
                fg,
                gov);
    }

    private CompatDatabase loadBaselineCompatDb() throws Exception {
        File assetFile = new File("../core/src/main/assets/compat_db_v1.json");
        if (!assetFile.exists()) {
            assetFile = new File("core/src/main/assets/compat_db_v1.json");
        }
        assertTrue("Expected core/src/main/assets/compat_db_v1.json to exist", assetFile.exists());
        try (FileInputStream fis = new FileInputStream(assetFile)) {
            return CompatDatabase.fromStream(fis);
        }
    }

    @Test
    public void enhancementPresetMappingAndTruthfulEffectiveState() throws Exception {
        MapStateBackend state = new MapStateBackend();
        PlatformRuntime rt = createRuntime(state, loadBaselineCompatDb());

        // All 7 presets must map cleanly without silently enabling experimental FrameGen
        for (PlatformRuntime.EnhancementPreset preset : PlatformRuntime.EnhancementPreset.values()) {
            PlatformRuntime.EffectiveRuntimeState eff = rt.applyEnhancementPreset(null, preset);
            assertEquals(preset, eff.requestedPreset);
            assertNotNull(eff.activeBackendId);
            assertNotNull(eff.activeSrAlgorithm);
            assertNotNull(eff.governorTier);
            assertFalse("Banner must never be empty", eff.conciseBannerText.isEmpty());
            // Experimental FrameGen must NEVER be silently enabled by preset switching alone
            assertEquals(FrameGenState.IDLE, eff.frameGenState);
        }

        // Verify specific preset SR algorithm recommendations
        rt.applyEnhancementPreset(null, PlatformRuntime.EnhancementPreset.PERFORMANCE);
        assertEquals(SrAlgorithm.AMD_CAS, rt.getDesiredSrConfig().getAlgorithm());

        rt.applyEnhancementPreset(null, PlatformRuntime.EnhancementPreset.QUALITY);
        assertEquals(SrAlgorithm.AMD_FSR1, rt.getDesiredSrConfig().getAlgorithm());

        rt.applyEnhancementPreset(null, PlatformRuntime.EnhancementPreset.REFRESH_ONLY);
        assertEquals(SrAlgorithm.NATIVE_BYPASS, rt.getDesiredSrConfig().getAlgorithm());
    }

    @Test
    public void backendManagerVendorRegistryAndCompatDbWiring() throws Exception {
        MapStateBackend state = new MapStateBackend();
        CompatDatabase db = loadBaselineCompatDb();
        PlatformRuntime rt = createRuntime(state, db);

        // 1. All 8 permission backends registered, Root disabled by default
        BackendManager bm = rt.getBackendManager();
        List<BackendReport> reports = bm.getReports();
        assertEquals(8, reports.size());
        assertFalse("Root MUST be disabled by default", bm.isRootOptIn());
        assertFalse(bm.isBackendEnabled(BackendId.ROOT));
        BackendReport rootReport = reports.stream()
                .filter(r -> r.getId() == BackendId.ROOT)
                .findFirst()
                .orElseThrow();
        assertEquals(BackendState.DISABLED_BY_USER, rootReport.getState());

        // 2. VendorRegistry resolves OPPO Find N6 (PLP120, ColorOS 17) & rejects HarmonyOS NEXT
        VendorRegistry vr = rt.getVendorRegistry();
        assertEquals(29, vr.size());

        DeviceIdentity findN6 = DeviceIdentity.builder()
                .manufacturer("OPPO")
                .brand("OPPO")
                .model("PLP120")
                .device("OP5D5BL1")
                .sdkInt(37)
                .romProperty(DeviceIdentity.PROP_OPLUS_ROM, "V17.0.1")
                .addService("oplusscreenmode", "com.oplus.screenmode.IOplusScreenMode")
                .addService("oplus_vrr_service", "vendor.oplus.hardware.display.vrr")
                .build();
        VendorRegistry.VendorResolution n6Res = vr.resolve(findN6);
        assertFalse(n6Res.isUnsupported());
        assertEquals(VendorId.OPPO_COLOROS, n6Res.getVendorId());
        assertEquals(VerificationStatus.VERIFIED, n6Res.getVerificationStatus());

        DeviceIdentity harmonyNext = DeviceIdentity.builder()
                .manufacturer("HUAWEI")
                .brand("HUAWEI")
                .model("ALN-AL00")
                .sdkInt(35)
                .romProperty(DeviceIdentity.PROP_HARMONY_NEXT, "5.0")
                .build();
        VendorRegistry.VendorResolution hmRes = vr.resolve(harmonyNext);
        assertTrue(hmRes.isUnsupported());
        assertEquals(VerificationStatus.UNSUPPORTED, hmRes.getVerificationStatus());

        // 3. CompatDatabase loads compat_db_v1.json and matches Find N6 entry truthfully
        assertTrue("compat_db_v1.json should contain baseline entries", db.size() >= 10);
        DeviceCapabilities n6Caps = DeviceCapabilities.builder()
                .manufacturer("OPPO")
                .brand("OPPO")
                .model("PLP120")
                .romFamily("ColorOS")
                .romVersion("17.0.1")
                .apiLevel(37)
                .build();
        CompatDatabase.MatchResult match = db.match(n6Caps);
        assertTrue(match.isMatched());
        assertEquals("oppo_find_n6_plp120_cos17", match.getEntry().getId());
        assertEquals(VerificationStatus.VERIFIED, match.getEntry().getStatus());

        // 4. Remote data-only validator rejects executable fields
        CompatDbSignatureVerifier.VerificationResult badPayload =
                rt.getSignatureVerifier().validateSafeRemotePayload(
                        "{\"schemaVersion\":1,\"entries\":[{\"id\":\"x\",\"shell\":\"rm -rf /\"}]}");
        assertFalse(badPayload.isValid());
    }

    @Test
    public void restoreDefaultsRollsBackSnapshotsAndStopsPipelines() throws Exception {
        MapStateBackend state = new MapStateBackend();
        state.putRaw(SnapshotValue.SCOPE_GLOBAL, "system", "peak_refresh_rate", "60.0");

        PlatformRuntime rt = createRuntime(state, loadBaselineCompatDb());

        // Capture pre-mutation snapshot & simulate applied setting change
        rt.getSnapshotManager().captureBeforeWrite(
                SnapshotValue.SCOPE_GLOBAL, "system", "peak_refresh_rate", "120.0");
        rt.getSnapshotManager().captureBeforeWrite(
                SnapshotValue.SCOPE_GLOBAL, "secure", "custom_absent_key", "1");
        state.putRaw(SnapshotValue.SCOPE_GLOBAL, "system", "peak_refresh_rate", "120.0");
        state.putRaw(SnapshotValue.SCOPE_GLOBAL, "secure", "custom_absent_key", "1");
        assertEquals(2, rt.getSnapshotManager().size());

        // Start SR bypass session & explicit opt-in experimental FrameGen
        rt.startSuperResolution(SrConfig.builder()
                .algorithm(SrAlgorithm.NATIVE_BYPASS)
                .presentationMode(SrPresentationMode.NATIVE_BYPASS)
                .build());
        rt.getFrameGenerationEngine().start(FrameGenConfig.builder().enabled(true).build());
        assertEquals(FrameGenState.RUNNING, rt.getFrameGenerationEngine().getState());
        rt.applyEnhancementPreset(null, PlatformRuntime.EnhancementPreset.QUALITY);

        // Execute One-Tap Restore Default
        PlatformRuntime.SafetyActionReport report = rt.restoreAllDefaults(null);
        assertFalse(report.emergencyStop);
        assertTrue(report.ok);
        assertEquals(2, report.recoveryReport.getRestoredCount());
        assertEquals("60.0", state.getRaw(SnapshotValue.SCOPE_GLOBAL, "system", "peak_refresh_rate"));
        assertNull("Previously absent key must be deleted on restore",
                state.getRaw(SnapshotValue.SCOPE_GLOBAL, "secure", "custom_absent_key"));
        assertEquals(0, rt.getSnapshotManager().size());
        assertEquals(SrState.STOPPED, rt.getSuperResolutionEngine().getState());
        assertEquals(FrameGenState.IDLE, rt.getFrameGenerationEngine().getState());
        assertEquals(GovernorTier.FULL_ENHANCED, rt.getPerformanceGovernor().getCurrentTier());
        assertEquals(PlatformRuntime.EnhancementPreset.AUTO_ENHANCE, rt.getRequestedPreset());
    }

    @Test
    public void emergencyStopForcesGovernorBypassAndFullRollback() throws Exception {
        MapStateBackend state = new MapStateBackend();
        state.putRaw(SnapshotValue.SCOPE_GLOBAL, "system", "min_refresh_rate", "60.0");
        PlatformRuntime rt = createRuntime(state, loadBaselineCompatDb());

        rt.getSnapshotManager().captureBeforeWrite(
                SnapshotValue.SCOPE_GLOBAL, "system", "min_refresh_rate", "120.0");
        // Even if externally modified to 90.0, Emergency Stop forces full rollback!
        state.putRaw(SnapshotValue.SCOPE_GLOBAL, "system", "min_refresh_rate", "90.0");

        rt.getFrameGenerationEngine().start(FrameGenConfig.builder().enabled(true).build());
        assertEquals(FrameGenState.RUNNING, rt.getFrameGenerationEngine().getState());

        PlatformRuntime.SafetyActionReport report = rt.emergencyStop(null);
        assertTrue(report.emergencyStop);
        assertTrue(report.ok);
        assertEquals("60.0", state.getRaw(SnapshotValue.SCOPE_GLOBAL, "system", "min_refresh_rate"));
        assertEquals(GovernorTier.NATIVE_BYPASS, rt.getPerformanceGovernor().getCurrentTier());
        assertEquals(FrameGenState.IDLE, rt.getFrameGenerationEngine().getState());
        assertEquals(SrState.STOPPED, rt.getSuperResolutionEngine().getState());
    }

    @Test
    public void wmConfirmSessionAutoRollsBackOn15SecondExpiry() throws Exception {
        MapStateBackend state = new MapStateBackend();
        PlatformRuntime rt = createRuntime(state, new CompatDatabase());
        rt.getSnapshotManager().captureBeforeWrite("resolution:display:0", "wm", "size", "810x1800");
        state.putRaw("resolution:display:0", "wm", "size", "810x1800");

        AtomicLong fakeNow = new AtomicLong(1_000L);
        WmConfirmSession session = new WmConfirmSession(
                "wm-test-1",
                0,
                "resolution:display:0",
                rt.getRecoveryManager(),
                fakeNow::get,
                null);
        session.startCountdown(WmConfirmSession.DEFAULT_COUNTDOWN_MS);
        assertTrue(session.isActive());

        // Advance past 15s without user confirmation -> must auto-rollback!
        fakeNow.addAndGet(15_001L);
        session.poll();
        assertEquals(WmConfirmSession.State.TIMED_OUT_RESTORED, session.getState());
        assertNull("Unconfirmed wm size override must be deleted/reset",
                state.getRaw("resolution:display:0", "wm", "size"));

        // Verify ResolutionEngine reports honest tier when no privileged wm backend is connected
        ResolutionPlan plan = rt.getResolutionEngine().plan(
                ResolutionRequest.builder().scaleRatio(0.75f).allowGlobalWmFallback(true).build(),
                35);
        assertEquals(ResolutionTier.NATIVE_PASSTHROUGH, plan.getSelectedTier());
    }

    @Test
    public void legacyV144AndNewPlatformClassesRemainIntact() {
        // Legacy v1.4.4 classes untouched and loadable
        Class<?>[] legacyClasses = new Class<?>[]{
                MainActivity.class,
                AppRulesActivity.class,
                RefreshController.class,
                DeviceProfile.class,
                Prefs.class,
                ShizukuBridge.class,
                HyperSwitch.class,
                MotionKit.class,
                RefreshTileService.class,
                AppRuleAccessibilityService.class,
                PowerSaveWatcherJobService.class,
                BootReceiver.class
        };
        for (Class<?> cls : legacyClasses) {
            assertNotNull("Legacy class missing: " + cls.getName(), cls);
        }

        // Verify streamlined v2.0.0 platform UI & service classes are loadable
        Class<?>[] platformClasses = new Class<?>[]{
                PlatformRuntime.class,
                HyperUiKit.class,
                DeviceCompatActivity.class,
                FpsOverlayService.class,
                FpsChartView.class,
                FpsSessionStore.class,
                MediaProjectionCaptureService.class
        };
        for (Class<?> cls : platformClasses) {
            assertNotNull("Platform UI class missing: " + cls.getName(), cls);
        }

        // Preserve v1.4.4 rate IDs and lock path labels
        assertEquals(Prefs.RATE_120, Prefs.getRateIdForHz(120f));
        assertEquals("140 级持久强锁", RefreshController.describeLockPath(RefreshController.PATH_PS140_NULL));
    }

    @Test
    public void surfaceFlingerFpsParserHandlesAndroid17LayersAndLatency() {
        String sfList = "RequestedLayerState{ActivityRecord{938 u0 com.hzlock.coloros/.MainActivity t1}#10 parentId=9}\n"
                + "RequestedLayerState{VRI-com.hzlock.coloros/com.hzlock.coloros.MainActivity#42487 parentId=42486}\n"
                + "RequestedLayerState{SurfaceView[com.miHoYo.Yuanshen/com.miHoYo.GetMobileInfo.MainActivity](BLAST)#888 parentId=887}\n";
        assertEquals("VRI-com.hzlock.coloros/com.hzlock.coloros.MainActivity#42487",
                FpsOverlayService.pickBestLayerForPackage(sfList, "com.hzlock.coloros"));
        assertEquals("SurfaceView[com.miHoYo.Yuanshen/com.miHoYo.GetMobileInfo.MainActivity](BLAST)#888",
                FpsOverlayService.pickBestLayerForPackage(sfList, "com.miHoYo.Yuanshen"));
        assertEquals("com.hzlock.coloros",
                FpsOverlayService.extractPackageName("topResumedActivity=ActivityRecord{938 u0 com.hzlock.coloros/.MainActivity t6077}"));

        // Simulate steady 60 FPS frames over 1 second on a 120Hz panel (8333333ns refresh period)
        long baseNs = 100_000_000_000L;
        StringBuilder sb = new StringBuilder("8333333\n");
        for (int i = 0; i < 60; i++) {
            long ts = baseNs + (i * 16_666_667L);
            sb.append(ts - 8_000_000L).append('\t').append(ts).append('\t').append(ts - 2_000_000L).append('\n');
        }
        long nowNs = baseNs + (59 * 16_666_667L) + 10_000_000L;
        FpsOverlayService.LatencySample s60 = FpsOverlayService.parseSurfaceFlingerLatency(sb.toString(), nowNs, 120f);
        assertTrue(s60.validHeader);
        assertEquals(120f, s60.panelHz, 0.5f);
        assertEquals(60f, s60.fps, 1.5f);

        // Idle screen (>520ms since last frame) -> rapidly drops to numeric 0 FPS (no 1s+ ghost latency)
        FpsOverlayService.LatencySample sIdle = FpsOverlayService.parseSurfaceFlingerLatency(
                sb.toString(), nowNs + 600_000_000L, 120f);
        assertTrue(sIdle.validHeader);
        assertEquals(0f, sIdle.fps, 0.01f);

        // Two sparse UI frames 8.33ms apart in an otherwise idle 500ms window -> ~4 FPS (NEVER fake 120 FPS!)
        long sparseBase = 200_000_000_000L;
        String sparseRaw = "8333333\n"
                + (sparseBase - 4_000_000L) + "\t" + sparseBase + "\t" + sparseBase + "\n"
                + (sparseBase + 4_333_333L) + "\t" + (sparseBase + 8_333_333L) + "\t" + (sparseBase + 8_333_333L) + "\n";
        FpsOverlayService.LatencySample sSparse = FpsOverlayService.parseSurfaceFlingerLatency(
                sparseRaw, sparseBase + 50_000_000L, 120f);
        assertTrue(sSparse.validHeader);
        assertTrue(sSparse.hasTimestamps);
        assertEquals(4f, sSparse.fps, 0.5f);

        // Header-only 8-byte response from empty WindowState container -> hasTimestamps=false so fallback probes next candidate!
        FpsOverlayService.LatencySample sEmpty = FpsOverlayService.parseSurfaceFlingerLatency("8333333\n", nowNs, 120f);
        assertTrue(sEmpty.validHeader);
        assertFalse(sEmpty.hasTimestamps);

        // Multi-candidate ordering: newest layer ID first + VRI ahead of legacy WindowState container
        String multiList = "RequestedLayerState{3c03bbf com.android.launcher/com.android.launcher.Launcher#21129 parentId=58}\n"
                + "RequestedLayerState{VRI-com.android.launcher/com.android.launcher.Launcher#41000 parentId=21129}\n"
                + "RequestedLayerState{VRI-com.android.launcher/com.android.launcher.Launcher#42998 parentId=21129}\n";
        List<String> cands = FpsOverlayService.pickCandidateLayersForPackage(multiList, "com.android.launcher");
        assertEquals(3, cands.size());
        assertEquals("VRI-com.android.launcher/com.android.launcher.Launcher#42998", cands.get(0));
        assertEquals("VRI-com.android.launcher/com.android.launcher.Launcher#41000", cands.get(1));
        assertEquals("org.telegram.messenger",
                FpsOverlayService.extractPackageName("  mCurrentFocus=Window{aa68f33 u0 org.telegram.messenger/org.telegram.ui.LaunchActivity}"));
    }

    @Test
    public void fpsSessionStoreComputesStatsPersistsAndExportsCsv() throws Exception {
        File dir = tempFolder.newFolder("fps_sessions_test");
        long t0 = 1_700_000_000_000L;
        java.util.ArrayList<FpsSessionStore.Sample> samples = new java.util.ArrayList<>();
        for (int i = 0; i < 100; i++) {
            float fps = (i == 50) ? 42.0f : 119.0f; // 1 drop to 42 FPS -> 1% Low should reflect ~42 FPS
            samples.add(new FpsSessionStore.Sample(
                    t0 + i * 280L,
                    "com.miHoYo.Yuanshen",
                    120.0f,
                    fps,
                    38.0f + (i * 0.02f)));
        }

        FpsSessionStore.SessionRecord saved =
                FpsSessionStore.saveSessionToDir(dir, "OPPO Find N6", samples);
        assertNotNull(saved);
        assertEquals(100, saved.stats.sampleCount);
        assertTrue(saved.stats.hasRealAppFps);
        assertEquals("com.miHoYo.Yuanshen", saved.stats.dominantPackage);
        assertEquals(42.0f, saved.stats.minFps, 0.1f);
        assertEquals(42.0f, saved.stats.onePercentLowFps, 0.5f);
        assertEquals(118.23f, saved.stats.avgFps, 0.2f);
        assertTrue(saved.stats.peakTempC >= 39.9f);

        String csv = FpsSessionStore.formatCsv(saved);
        assertTrue(csv.contains("# smoothnya_fps_v1"));
        assertTrue(csv.contains("timestamp_ms,elapsed_s,package,display_hz,fps,frame_time_ms,battery_temp_c"));
        assertTrue(csv.contains("com.miHoYo.Yuanshen"));

        List<FpsSessionStore.SessionRecord> loaded = FpsSessionStore.loadAllSessionsFromDir(dir);
        assertEquals(1, loaded.size());
        assertEquals(100, loaded.get(0).samples.size());
        assertEquals(42.0f, loaded.get(0).stats.onePercentLowFps, 0.5f);

        String summary = FpsSessionStore.formatShareableSummary(loaded.get(0));
        assertTrue(summary.contains("OPPO Find N6"));
        assertTrue(summary.contains("1% Low"));

        assertTrue(FpsSessionStore.deleteSessionFromDir(dir, saved.id));
        assertTrue(FpsSessionStore.loadAllSessionsFromDir(dir).isEmpty());
    }

    @Test
    public void brightnessLockControllerCalibratesOemScaleDetectsDriftAndThermalCap() {
        // 1. Safe floor clamp (never allows locking screen to 0% blackout)
        assertEquals(0.05f, BrightnessLockController.clampTargetFloat(0.0f), 0.001f);
        assertEquals(0.05f, BrightnessLockController.clampTargetFloat(-0.5f), 0.001f);
        assertEquals(1.00f, BrightnessLockController.clampTargetFloat(1.8f), 0.001f);
        assertEquals(80, BrightnessLockController.floatToPercent(0.80f));
        assertEquals(0.80f, BrightnessLockController.percentToFloat(80), 0.001f);

        // 2. AOSP HLG perceptual gamma <-> linear float round-trip (50% slider ~ 0.083 linear, NOT 0.50!)
        float lin50 = BrightnessLockController.perceptualToLinearFloat(0.50f, 0.0f, 1.0f);
        assertEquals(1.0f / 12.0f, lin50, 0.003f);
        assertEquals(0.50f, BrightnessLockController.linearFloatToPerceptual(lin50, 0.0f, 1.0f), 0.005f);
        float lin80 = BrightnessLockController.perceptualToLinearFloat(0.80f, 0.0f, 1.0f);
        assertTrue("80% perceptual should map to ~0.34 linear, got " + lin80, lin80 > 0.30f && lin80 < 0.40f);
        assertEquals(0.80f, BrightnessLockController.linearFloatToPerceptual(lin80, 0.0f, 1.0f), 0.005f);

        // 3. Cross-OEM panel scale inference & explicit user override
        assertEquals(255, BrightnessLockController.inferMaxBrightnessInt(0, 255, 128));
        assertEquals(4095, BrightnessLockController.inferMaxBrightnessInt(0, 4095, 2048));
        assertEquals(4095, BrightnessLockController.inferMaxBrightnessInt(0, 255, 3100));
        assertEquals(8191, BrightnessLockController.inferMaxBrightnessInt(0, 255, 6200));
        assertEquals(16383, BrightnessLockController.inferMaxBrightnessInt(0, 255, 12000));
        assertEquals(8191, BrightnessLockController.inferMaxBrightnessInt(8191, 255, 100));

        // 4. Accurate raw integer mapping & drift detection (tolerance ~1.2%)
        int raw80 = BrightnessLockController.perceptualToRawInt(0.80f, 1, 8191);
        assertTrue("80% on 8191 panel should be ~6553, got " + raw80, raw80 >= 6540 && raw80 <= 6565);
        assertEquals(0.80f, BrightnessLockController.rawIntToPerceptual(raw80, 1, 8191), 0.01f);
        assertFalse(BrightnessLockController.isRawIntDrifted(raw80 - 20, raw80, 8191));
        assertTrue(BrightnessLockController.isRawIntDrifted(raw80 - 400, raw80, 8191));
        assertTrue(BrightnessLockController.isRawIntDimmedBelow(raw80 - 400, raw80, 8191));
        assertFalse(BrightnessLockController.isRawIntDimmedBelow(raw80 + 400, raw80, 8191));

        // 5. Real dumpsys display hardware output & HBM-boundary vs thermal-cap separation
        String throttledDump = "  mScreenBrightness=0.45\n"
                + "  mCachedBrightnessInfo.brightnessMax=0.62\n"
                + "  mCachedBrightnessInfo.brightnessMaxReason=thermal\n"
                + "  mAppliedLowPower=false\n";
        BrightnessLockController.DisplayHardwareSnapshot hwThrottled =
                BrightnessLockController.parseDisplayHardwareSnapshot(throttledDump, 0.80f);
        assertTrue(hwThrottled.valid);
        assertEquals("mScreenBrightness", hwThrottled.sourceField);
        assertEquals(0.45f, hwThrottled.actualLinear, 0.005f);
        assertTrue(hwThrottled.thermalCapping);
        assertEquals(0.62f, hwThrottled.brightnessMax, 0.005f);

        // Normal SDR ceiling at hbmTransitionPoint with brightnessMaxReason=0 MUST NOT false-flag thermal!
        String hbmBoundaryDump = "  mCurrentScreenBrightness=0.35\n"
                + "  mCachedBrightnessInfo.hbmTransitionPoint=0.65\n"
                + "  mCachedBrightnessInfo.brightnessMax=0.65\n"
                + "  mCachedBrightnessInfo.brightnessMaxReason=0\n"
                + "  mAppliedLowPower=true\n";
        BrightnessLockController.DisplayHardwareSnapshot hwHbm =
                BrightnessLockController.parseDisplayHardwareSnapshot(hbmBoundaryDump, 0.80f);
        assertTrue(hwHbm.valid);
        assertEquals(0.35f, hwHbm.actualLinear, 0.005f);
        assertFalse(hwHbm.thermalCapping);
        assertTrue(hwHbm.appliedLowPower);
    }

    @Test
    public void securityHardeningRejectsShellInjectionPathTraversalAndCsvFormulas() throws Exception {
        // 1. Strict POSIX single-quote encoding neutralizes $, backticks, backslashes, quotes, and newlines
        String evilLayer = "VRI-com.evil/Act$(id)`whoami`\"\\';rm -rf /\n#1";
        String quoted = FpsOverlayService.quotePosixShellArg(evilLayer);
        assertTrue(quoted.startsWith("'") && quoted.endsWith("'"));
        assertFalse(quoted.contains("\n"));
        assertTrue(quoted.contains("'\\''"));

        // 2. Session delete rejects path traversal IDs strictly
        File dir = tempFolder.newFolder("sec_sessions_test");
        File innocent = new File(dir.getParentFile(), "innocent.csv");
        assertTrue(innocent.createNewFile());
        assertFalse(FpsSessionStore.deleteSessionFromDir(dir, "../innocent"));
        assertFalse(FpsSessionStore.deleteSessionFromDir(dir, "..\\innocent"));
        assertFalse(FpsSessionStore.deleteSessionFromDir(dir, "fps_123/../../innocent"));
        assertTrue("Innocent file outside session dir must remain intact", innocent.exists());

        // 3. CSV export neutralizes spreadsheet formula prefixes (=, +, -, @)
        java.util.ArrayList<FpsSessionStore.Sample> samples = new java.util.ArrayList<>();
        samples.add(new FpsSessionStore.Sample(1_700_000_000_000L, "=HYPERLINK(\"x\")", 120f, 60f, 35f));
        FpsSessionStore.SessionRecord rec = FpsSessionStore.saveSessionToDir(dir, "=CMD|' /C calc'!A0", samples);
        String csv = FpsSessionStore.formatCsv(rec);
        assertTrue(csv.contains("# device='=CMD|' /C calc'!A0"));
        assertTrue(csv.contains(",'=HYPERLINK(\"x\"),"));
    }
}
