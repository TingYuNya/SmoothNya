package com.hzlock.coloros.core.governor;

import android.content.Context;
import android.os.PowerManager;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Unit tests for {@link FrameTimeWindow}, {@link TelemetrySnapshot},
 * {@link ThermalAndSysfsReader}, {@link GovernorPolicy}, and {@link PerformanceGovernor}.
 */
public class PerformanceGovernorTest {

    // -------------------------------------------------------------------------
    // FrameTimeWindow Exact P95, 1% Low FPS & Dropped Frame Math
    // -------------------------------------------------------------------------

    @Test
    public void frameTimeWindowReturnsNaNWhenInsufficientSamples() {
        FrameTimeWindow window = new FrameTimeWindow(100, 5, 16.6667f);

        assertFalse(window.hasSufficientSamples());
        assertTrue(Float.isNaN(window.getAvgFrameTimeMs()));
        assertTrue(Float.isNaN(window.getP95FrameTimeMs()));
        assertTrue(Float.isNaN(window.getOnePercentLowFps()));
        assertTrue(Float.isNaN(window.getRealFps()));
        assertTrue(Float.isNaN(window.getDroppedFrameRate()));

        // Record 4 durations (< minSamples=5): still NaN
        for (int i = 0; i < 4; i++) {
            assertTrue(window.recordFrameDurationMs(16.0f));
        }
        assertEquals(4, window.getSampleCount());
        assertTrue(Float.isNaN(window.getP95FrameTimeMs()));
        assertTrue(Float.isNaN(window.getOnePercentLowFps()));

        // 5th sample unlocks real statistics
        assertTrue(window.recordFrameDurationMs(16.0f));
        assertTrue(window.hasSufficientSamples());
        assertEquals(16.0f, window.getAvgFrameTimeMs(), 0.001f);
        assertEquals(16.0f, window.getP95FrameTimeMs(), 0.001f);
        assertEquals(62.5f, window.getRealFps(), 0.01f);
        assertEquals(62.5f, window.getOnePercentLowFps(), 0.01f);
    }

    @Test
    public void frameTimeWindowComputesExactP95AndOnePercentLowFromRealTimestamps() {
        // 60Hz budget = 16.6667ms -> dropped threshold = 16.6667 * 1.5 = 25.0ms
        FrameTimeWindow window = new FrameTimeWindow(100, 5, 1000.0f / 60.0f);

        long tsNs = 1_000_000_000L;
        assertFalse(window.recordFrameTimestampNs(tsNs)); // Baseline timestamp

        // 94 frames at 10.0ms, 5 frames at 20.0ms, 1 spike frame at 50.0ms (total 100 intervals)
        for (int i = 0; i < 94; i++) {
            tsNs += 10_000_000L;
            assertTrue(window.recordFrameTimestampNs(tsNs));
        }
        for (int i = 0; i < 5; i++) {
            tsNs += 20_000_000L;
            assertTrue(window.recordFrameTimestampNs(tsNs));
        }
        tsNs += 50_000_000L;
        assertTrue(window.recordFrameTimestampNs(tsNs));

        assertEquals(100, window.getSampleCount());

        // Avg = (94*10 + 5*20 + 50) / 100 = 1090 / 100 = 10.9ms
        assertEquals(10.9f, window.getAvgFrameTimeMs(), 0.001f);
        // Real FPS = 1000 / 10.9 = 91.7431
        assertEquals(1000.0f / 10.9f, window.getRealFps(), 0.01f);
        // Sorted indices: [0..93]=10.0, [94..98]=20.0, [99]=50.0 -> ceil(0.95*100)-1 = 94 -> 20.0ms
        assertEquals(20.0f, window.getP95FrameTimeMs(), 0.001f);
        // Slowest 1% = ceil(100 * 0.01) = 1 frame = 50.0ms -> 1000 / 50 = 20.0 FPS
        assertEquals(20.0f, window.getOnePercentLowFps(), 0.01f);
        // Dropped (> 25.0ms): 1 of 100 = 0.01
        assertEquals(0.01f, window.getDroppedFrameRate(), 0.0001f);

        // Atomic snapshot matches individual getters
        FrameTimeWindow.Stats stats = window.snapshot();
        assertEquals(100, stats.getSampleCount());
        assertEquals(20.0f, stats.getP95FrameTimeMs(), 0.001f);
        assertEquals(20.0f, stats.getOnePercentLowFps(), 0.01f);
        assertEquals(0.01f, stats.getDroppedFrameRate(), 0.0001f);
    }

    @Test
    public void frameTimeWindowOnePercentLowAveragesSlowestSubsetAndEvictsOldSpikesOnWrap() {
        FrameTimeWindow window = new FrameTimeWindow(200, 5, 16.6667f);

        // 198 frames at 10ms, 1 at 40ms, 1 at 60ms -> slowest 1% = 2 frames, mean = 50ms -> 20 FPS
        for (int i = 0; i < 198; i++) {
            window.recordFrameDurationMs(10.0f);
        }
        window.recordFrameDurationMs(40.0f);
        window.recordFrameDurationMs(60.0f);

        assertEquals(20.0f, window.getOnePercentLowFps(), 0.01f);
        assertEquals(10.0f, window.getP95FrameTimeMs(), 0.001f);

        // Overwrite full ring buffer with smooth 8.0ms frames -> spikes evicted
        for (int i = 0; i < 200; i++) {
            window.recordFrameDurationMs(8.0f);
        }
        assertEquals(8.0f, window.getP95FrameTimeMs(), 0.001f);
        assertEquals(125.0f, window.getOnePercentLowFps(), 0.01f);
        assertEquals(0.0f, window.getDroppedFrameRate(), 0.0001f);
    }

    // -------------------------------------------------------------------------
    // Truthful Telemetry N/A Formatting & Read-Only Parsers
    // -------------------------------------------------------------------------

    @Test
    public void telemetrySnapshotFormatsAllSixteenUnreadableMetricsAsNA() {
        TelemetrySnapshot empty = TelemetrySnapshot.empty(1234L);
        Map<String, String> formatted = empty.toFormattedMap();

        assertEquals(16, formatted.size());
        for (Map.Entry<String, String> entry : formatted.entrySet()) {
            assertEquals("Expected N/A for " + entry.getKey(), "N/A", entry.getValue());
        }
        assertFalse(empty.hasAnyGovernorSignal());

        assertEquals("N/A", TelemetrySnapshot.formatMetric(TelemetrySnapshot.UNAVAILABLE, "FPS"));
        assertEquals("N/A", TelemetrySnapshot.formatMetric(Float.POSITIVE_INFINITY, "ms"));
        assertEquals("N/A", TelemetrySnapshot.formatIntMetric(TelemetrySnapshot.INT_UNAVAILABLE, "frames"));
        assertEquals("N/A", TelemetrySnapshot.formatThermalStatus(TelemetrySnapshot.INT_UNAVAILABLE));
        assertEquals("N/A", TelemetrySnapshot.formatPercentMetric(Float.NaN));

        // Verify valid formatting
        assertEquals("60.0 FPS", TelemetrySnapshot.formatMetric(60.0f, "FPS"));
        assertEquals("16.7 ms", TelemetrySnapshot.formatMetric(16.67f, "ms"));
        assertEquals("41.5°C", TelemetrySnapshot.formatMetric(41.5f, "°C"));
        assertEquals("5.0%", TelemetrySnapshot.formatPercentMetric(0.05f));
        assertEquals("MODERATE", TelemetrySnapshot.formatThermalStatus(PowerManager.THERMAL_STATUS_MODERATE));
    }

    @Test
    public void thermalAndSysfsReaderHandlesApi28GuardSysfsDenialPowerWattsAndTimeStats() {
        // API 28 guard for PowerManager.getCurrentThermalStatus()
        ThermalAndSysfsReader api28Reader = new ThermalAndSysfsReader(
                new File("nonexistent_sysfs_dir_for_test"), 28, false);
        assertEquals(TelemetrySnapshot.INT_UNAVAILABLE, api28Reader.readAndroidThermalStatus(mock(Context.class)));

        // Nonexistent / SELinux-denied sysfs directory returns NaN -> "N/A"
        ThermalAndSysfsReader.SysfsThermalReading missingSysfs = api28Reader.readSysfsThermalZones();
        assertTrue(Float.isNaN(missingSysfs.getCpuTempC()));
        assertTrue(Float.isNaN(missingSysfs.getGpuTempC()));
        assertTrue(Float.isNaN(missingSysfs.getBatteryTempC()));
        assertEquals("N/A", TelemetrySnapshot.formatMetric(missingSysfs.getGpuTempC(), "°C"));

        // Sysfs zone classification (millidegrees, decidegrees, garbage rejection)
        Map<String, String> zones = new LinkedHashMap<>();
        zones.put("cpu-0-0#0", "68500");
        zones.put("cpu-1-0#1", "72400");
        zones.put("gpuss-0#2", "65200");
        zones.put("battery#3", "395");
        zones.put("broken-sensor#4", "-273000");
        ThermalAndSysfsReader.SysfsThermalReading parsed = ThermalAndSysfsReader.classifyThermalZones(zones);
        assertEquals(72.4f, parsed.getCpuTempC(), 0.05f);
        assertEquals(65.2f, parsed.getGpuTempC(), 0.05f);
        assertEquals(39.5f, parsed.getBatteryTempC(), 0.05f);

        // Power watts (µA vs mA, single vs dual cell)
        assertEquals(4.2f, ThermalAndSysfsReader.computePowerWatts(-1_000_000, 4200, false), 0.01f);
        assertEquals(8.4f, ThermalAndSysfsReader.computePowerWatts(-1_000_000, 4200, true), 0.01f);
        assertEquals(4.0f, ThermalAndSysfsReader.computePowerWatts(-1000, 4000, false), 0.01f);
        assertTrue(Float.isNaN(ThermalAndSysfsReader.computePowerWatts(Integer.MIN_VALUE, 4000, false)));

        // SurfaceFlinger --timestats -dump parser + 120Hz quantization snap (125.0 -> 120.0 FPS)
        String dump = ""
                + "layerName = StatusBar#0\n"
                + "packageName = com.android.systemui\n"
                + "totalFrames = 500\n"
                + "averageFPS = 60.000\n"
                + "\n"
                + "layerName = SmoothNyaOverlay#1\n"
                + "packageName = com.hzlock.coloros\n"
                + "totalFrames = 400\n"
                + "averageFPS = 120.000\n"
                + "\n"
                + "layerName = SurfaceView[com.miHoYo.GenshinImpact/com.miHoYo.MainActivity](BLAST)#42\n"
                + "packageName = com.miHoYo.GenshinImpact\n"
                + "totalFrames = 240\n"
                + "droppedFrames = 6\n"
                + "averageFPS = 125.000\n";

        ThermalAndSysfsReader.TimeStatsResult tsResult = ThermalAndSysfsReader.parseSurfaceFlingerTimeStats(
                dump, "com.miHoYo.GenshinImpact", 120.0f);
        assertTrue(tsResult.isAvailable());
        assertTrue(tsResult.getLayerName().contains("GenshinImpact"));
        assertEquals(125.0f, tsResult.getRawAverageFps(), 0.01f);
        assertEquals(120.0f, tsResult.getSnappedFps(), 0.01f);
        assertEquals(6.0f / 240.0f, tsResult.getDroppedFrameRate(), 0.0001f);

        // Empty dump yields unavailable
        assertFalse(ThermalAndSysfsReader.parseSurfaceFlingerTimeStats("", null, 120.0f).isAvailable());
    }

    // -------------------------------------------------------------------------
    // Strict Ordered Thermal Step-Down
    // -------------------------------------------------------------------------

    @Test
    public void sustainedOverheatingStepsStrictlyThroughAllFourTiersInOrder() {
        GovernorPolicy policy = GovernorPolicy.builder()
                .targetFps(60.0f)
                .degradeSustainMs(3_000L)
                .degradeStepCooldownMs(3_000L)
                .recoverCooldownMs(15_000L)
                .build();
        PerformanceGovernor governor = new PerformanceGovernor(policy);

        List<GovernorTier> observedTransitions = new ArrayList<>();
        governor.addListener((decision, telemetry) -> observedTransitions.add(decision.getNewTier()));

        assertEquals(GovernorTier.FULL_ENHANCED, governor.getCurrentTier());

        // t=0: overheating starts -> must NOT step down immediately (needs 3s sustain)
        GovernorDecision d0 = governor.evaluate(overheatingSnapshot(0L, 42.5f));
        assertFalse(d0.isChanged());
        assertEquals(GovernorTier.FULL_ENHANCED, d0.getNewTier());
        assertFalse(d0.isPauseFrameGen());
        assertFalse(d0.isReduceSuperRes());
        assertFalse(d0.isForceNativeBypass());

        // t=2999: still below sustain window
        GovernorDecision dBefore = governor.evaluate(overheatingSnapshot(2_999L, 42.6f));
        assertFalse(dBefore.isChanged());
        assertEquals(GovernorTier.FULL_ENHANCED, governor.getCurrentTier());

        // t=3000: Step 1 -> FULL_ENHANCED -> FRAMEGEN_PAUSED
        GovernorDecision d1 = governor.evaluate(overheatingSnapshot(3_000L, 42.8f));
        assertTrue(d1.isChanged());
        assertEquals(GovernorTier.FULL_ENHANCED, d1.getPreviousTier());
        assertEquals(GovernorTier.FRAMEGEN_PAUSED, d1.getNewTier());
        assertTrue(d1.isPauseFrameGen());
        assertFalse(d1.isReduceSuperRes());
        assertFalse(d1.isForceNativeBypass());

        // t=5500: still cooling step interval -> remains FRAMEGEN_PAUSED
        assertFalse(governor.evaluate(overheatingSnapshot(5_500L, 43.0f)).isChanged());
        assertEquals(GovernorTier.FRAMEGEN_PAUSED, governor.getCurrentTier());

        // t=6000: Step 2 -> FRAMEGEN_PAUSED -> SR_REDUCED
        GovernorDecision d2 = governor.evaluate(overheatingSnapshot(6_000L, 43.2f));
        assertTrue(d2.isChanged());
        assertEquals(GovernorTier.FRAMEGEN_PAUSED, d2.getPreviousTier());
        assertEquals(GovernorTier.SR_REDUCED, d2.getNewTier());
        assertTrue(d2.isPauseFrameGen());
        assertTrue(d2.isReduceSuperRes());
        assertFalse(d2.isForceNativeBypass());

        // t=9000: Step 3 -> SR_REDUCED -> NATIVE_BYPASS
        GovernorDecision d3 = governor.evaluate(overheatingSnapshot(9_000L, 43.5f));
        assertTrue(d3.isChanged());
        assertEquals(GovernorTier.SR_REDUCED, d3.getPreviousTier());
        assertEquals(GovernorTier.NATIVE_BYPASS, d3.getNewTier());
        assertTrue(d3.isPauseFrameGen());
        assertTrue(d3.isReduceSuperRes());
        assertTrue(d3.isForceNativeBypass());

        // t=12000: saturates cleanly at NATIVE_BYPASS
        GovernorDecision d4 = governor.evaluate(overheatingSnapshot(12_000L, 44.0f));
        assertFalse(d4.isChanged());
        assertEquals(GovernorTier.NATIVE_BYPASS, d4.getNewTier());

        // Verify listener and history captured exact ordered sequence
        assertEquals(3, governor.getDecisionHistory().size());
        assertEquals(
                List.of(GovernorTier.FRAMEGEN_PAUSED, GovernorTier.SR_REDUCED, GovernorTier.NATIVE_BYPASS),
                observedTransitions);
    }

    // -------------------------------------------------------------------------
    // Hysteresis Anti-Oscillation & Recovery Cooldown
    // -------------------------------------------------------------------------

    @Test
    public void hysteresisDeadbandAndCooldownPreventRapidOscillationNearThreshold() {
        GovernorPolicy policy = GovernorPolicy.builder()
                .targetFps(60.0f) // budget = 16.67ms; degrade p95 > 20.83ms; recover p95 <= 14.17ms
                .degradeBatteryTempC(42.0f)
                .recoverMaxBatteryTempC(38.0f)
                .degradeSustainMs(3_000L)
                .degradeStepCooldownMs(3_000L)
                .recoverCooldownMs(15_000L)
                .build();
        PerformanceGovernor governor = new PerformanceGovernor(policy);

        // Trigger step down to FRAMEGEN_PAUSED at t=3000 via sustained p95 overrun + moderate thermal
        governor.evaluate(TelemetrySnapshot.builder()
                .androidThermalStatus(PowerManager.THERMAL_STATUS_MODERATE)
                .batteryTempC(42.2f)
                .p95FrameTimeMs(23.0f)
                .timestampMs(0L)
                .build());
        GovernorDecision steppedDown = governor.evaluate(TelemetrySnapshot.builder()
                .androidThermalStatus(PowerManager.THERMAL_STATUS_MODERATE)
                .batteryTempC(42.3f)
                .p95FrameTimeMs(23.5f)
                .timestampMs(3_000L)
                .build());
        assertEquals(GovernorTier.FRAMEGEN_PAUSED, steppedDown.getNewTier());

        // Fluctuate inside deadband (38C < batt < 42C, 14.17ms < p95 <= 20.83ms) for 30 seconds:
        // Must NEVER flip back up or down!
        long t = 5_000L;
        for (int i = 0; i < 10; i++) {
            float temp = (i % 2 == 0) ? 41.5f : 39.0f;
            float p95 = (i % 2 == 0) ? 19.5f : 15.5f;
            GovernorDecision hold = governor.evaluate(TelemetrySnapshot.builder()
                    .androidThermalStatus(PowerManager.THERMAL_STATUS_LIGHT)
                    .batteryTempC(temp)
                    .p95FrameTimeMs(p95)
                    .timestampMs(t)
                    .build());
            assertFalse("Should not oscillate in deadband at t=" + t, hold.isChanged());
            assertEquals(GovernorTier.FRAMEGEN_PAUSED, governor.getCurrentTier());
            t += 3_000L;
        }
        // Last deadband sample was at t = 32_000L.

        // Now drop solidly into healthy recovery band (thermal=LIGHT, batt=36.5C, p95=12.0ms).
        // Must respect full 15_000ms cooldown after last deadband sample (32_000 + 15_000 = 47_000)!
        GovernorDecision tooEarly1 = governor.evaluate(healthySnapshot(37_000L));
        assertFalse(tooEarly1.isChanged());
        assertEquals(GovernorTier.FRAMEGEN_PAUSED, governor.getCurrentTier());

        GovernorDecision tooEarly2 = governor.evaluate(healthySnapshot(46_999L));
        assertFalse(tooEarly2.isChanged());
        assertEquals(GovernorTier.FRAMEGEN_PAUSED, governor.getCurrentTier());

        // At t=47_000L (exact 15s cooldown elapsed): steps up cleanly to FULL_ENHANCED!
        GovernorDecision recovered = governor.evaluate(healthySnapshot(47_000L));
        assertTrue(recovered.isChanged());
        assertEquals(GovernorTier.FRAMEGEN_PAUSED, recovered.getPreviousTier());
        assertEquals(GovernorTier.FULL_ENHANCED, recovered.getNewTier());
        assertFalse(recovered.isPauseFrameGen());
        assertFalse(recovered.isReduceSuperRes());
        assertFalse(recovered.isForceNativeBypass());
    }

    @Test
    public void multiTierRecoveryStepsUpStrictlyOneTierPerCooldownAndIgnoresBlindTelemetry() {
        PerformanceGovernor governor = new PerformanceGovernor(GovernorPolicy.defaults());

        // Jump to NATIVE_BYPASS at t=1_000
        governor.evaluate(TelemetrySnapshot.builder()
                .androidThermalStatus(PowerManager.THERMAL_STATUS_CRITICAL)
                .batteryTempC(45.0f)
                .timestampMs(1_000L)
                .build());
        assertEquals(GovernorTier.NATIVE_BYPASS, governor.getCurrentTier());

        // Empty/unreadable telemetry after 30s must NOT blindly recover
        GovernorDecision blind = governor.evaluate(TelemetrySnapshot.empty(31_000L));
        assertFalse(blind.isChanged());
        assertEquals(GovernorTier.NATIVE_BYPASS, governor.getCurrentTier());

        // Now healthy telemetry arrives: must wait 15s from last non-recoverable (31_000 -> 46_000)
        assertFalse(governor.evaluate(healthySnapshot(45_000L)).isChanged());
        assertEquals(GovernorTier.NATIVE_BYPASS, governor.getCurrentTier());

        // t=46_000: NATIVE_BYPASS -> SR_REDUCED (strictly 1 step!)
        GovernorDecision up1 = governor.evaluate(healthySnapshot(46_000L));
        assertTrue(up1.isChanged());
        assertEquals(GovernorTier.SR_REDUCED, up1.getNewTier());

        // t=55_000 (< 15s after up1): stays SR_REDUCED
        assertFalse(governor.evaluate(healthySnapshot(55_000L)).isChanged());
        assertEquals(GovernorTier.SR_REDUCED, governor.getCurrentTier());

        // t=61_000 (15s after up1): SR_REDUCED -> FRAMEGEN_PAUSED
        GovernorDecision up2 = governor.evaluate(healthySnapshot(61_000L));
        assertTrue(up2.isChanged());
        assertEquals(GovernorTier.FRAMEGEN_PAUSED, up2.getNewTier());

        // t=76_000 (15s after up2): FRAMEGEN_PAUSED -> FULL_ENHANCED
        GovernorDecision up3 = governor.evaluate(healthySnapshot(76_000L));
        assertTrue(up3.isChanged());
        assertEquals(GovernorTier.FULL_ENHANCED, up3.getNewTier());
    }

    // -------------------------------------------------------------------------
    // Critical Thermal Immediate Bypass
    // -------------------------------------------------------------------------

    @Test
    public void criticalThermalImmediatelyBypassesToNativeBypassWithZeroSustainDelay() {
        PerformanceGovernor governor = new PerformanceGovernor(GovernorPolicy.defaults());
        assertEquals(GovernorTier.FULL_ENHANCED, governor.getCurrentTier());

        // Single snapshot with THERMAL_STATUS_CRITICAL must bypass immediately from FULL_ENHANCED
        GovernorDecision critical = governor.evaluate(TelemetrySnapshot.builder()
                .androidThermalStatus(PowerManager.THERMAL_STATUS_CRITICAL)
                .batteryTempC(44.0f)
                .p95FrameTimeMs(12.0f)
                .timestampMs(500L)
                .build());

        assertTrue(critical.isChanged());
        assertEquals(GovernorTier.FULL_ENHANCED, critical.getPreviousTier());
        assertEquals(GovernorTier.NATIVE_BYPASS, critical.getNewTier());
        assertTrue(critical.isPauseFrameGen());
        assertTrue(critical.isReduceSuperRes());
        assertTrue(critical.isForceNativeBypass());
        assertTrue(critical.getReason().contains("emergency_thermal_status"));
        assertNotNull(governor.getLatestTelemetry());
        assertEquals(PowerManager.THERMAL_STATUS_CRITICAL,
                governor.getLatestTelemetry().getAndroidThermalStatus());

        // Also test emergency battery temperature trigger from a fresh governor
        PerformanceGovernor battGov = new PerformanceGovernor(GovernorPolicy.defaults());
        GovernorDecision battEmergency = battGov.evaluate(TelemetrySnapshot.builder()
                .batteryTempC(47.5f)
                .timestampMs(100L)
                .build());
        assertTrue(battEmergency.isChanged());
        assertEquals(GovernorTier.NATIVE_BYPASS, battEmergency.getNewTier());
        assertTrue(battEmergency.isForceNativeBypass());
    }

    private static TelemetrySnapshot overheatingSnapshot(long timestampMs, float batteryTempC) {
        return TelemetrySnapshot.builder()
                .androidThermalStatus(PowerManager.THERMAL_STATUS_MODERATE)
                .batteryTempC(batteryTempC)
                .p95FrameTimeMs(22.0f)
                .timestampMs(timestampMs)
                .build();
    }

    private static TelemetrySnapshot healthySnapshot(long timestampMs) {
        return TelemetrySnapshot.builder()
                .androidThermalStatus(PowerManager.THERMAL_STATUS_LIGHT)
                .batteryTempC(36.0f)
                .p95FrameTimeMs(12.0f)
                .droppedFrameRate(0.005f)
                .timestampMs(timestampMs)
                .build();
    }
}
