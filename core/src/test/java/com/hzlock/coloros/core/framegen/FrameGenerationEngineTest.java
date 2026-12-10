package com.hzlock.coloros.core.framegen;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class FrameGenerationEngineTest {

    private static final int W = 32;
    private static final int H = 32;

    /**
     * Renders a dark background (luma ~20) with a bright textured square block (8x8) placed at
     * (blockX, blockY) so pyramidal optical flow has clean spatial gradients to track.
     */
    private static byte[] makeMovingBlockFrame(int width, int height, int blockX, int blockY, int size) {
        byte[] rgba = new byte[width * height * 4];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int idx = (y * width + x) * 4;
                boolean inside = x >= blockX && x < blockX + size && y >= blockY && y < blockY + size;
                if (inside) {
                    int localX = x - blockX;
                    int localY = y - blockY;
                    int shade = 220 + ((localX + localY) % 3) * 12;
                    rgba[idx] = (byte) Math.min(255, shade);
                    rgba[idx + 1] = (byte) Math.min(255, shade);
                    rgba[idx + 2] = (byte) Math.min(255, shade);
                    rgba[idx + 3] = (byte) 255;
                } else {
                    rgba[idx] = 16;
                    rgba[idx + 1] = 18;
                    rgba[idx + 2] = 22;
                    rgba[idx + 3] = (byte) 255;
                }
            }
        }
        return rgba;
    }

    private static byte[] makeSolidFrame(int width, int height, int r, int g, int b) {
        byte[] rgba = new byte[width * height * 4];
        for (int i = 0; i < width * height; i++) {
            rgba[i * 4] = (byte) r;
            rgba[i * 4 + 1] = (byte) g;
            rgba[i * 4 + 2] = (byte) b;
            rgba[i * 4 + 3] = (byte) 255;
        }
        return rgba;
    }

    private static double meanPatchLuma(byte[] rgba, int width, int x0, int y0, int x1, int y1) {
        double sum = 0.0;
        int count = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int idx = (y * width + x) * 4;
                int r = rgba[idx] & 0xFF;
                int g = rgba[idx + 1] & 0xFF;
                int b = rgba[idx + 2] & 0xFF;
                sum += 0.2126 * r + 0.7152 * g + 0.0722 * b;
                count++;
            }
        }
        return count > 0 ? sum / count : 0.0;
    }

    @Test
    public void defaultsToExperimentalDisabledAndPassesThroughWithoutSynthesizing() {
        List<FrameGenerationEngine.PresentedFrame> presented = new ArrayList<>();
        FrameGenerationEngine engine = FrameGenerationEngine.builder()
                .presentationSink(presented::add)
                .initialDisplayHz(120.0)
                .build();

        FrameGenConfig defaultCfg = FrameGenConfig.defaultExperimentalDisabled();
        assertFalse(defaultCfg.isEnabled());

        FrameGenTelemetry startTelemetry = engine.start(defaultCfg);
        assertEquals(FrameGenState.IDLE, startTelemetry.getState());
        assertFalse(startTelemetry.isSimpleLinearBlend());
        assertTrue(startTelemetry.isExperimental());
        assertEquals(120.0, startTelemetry.getDisplayHz(), 1e-6);

        byte[] f0 = makeMovingBlockFrame(W, H, 6, 12, 8);
        byte[] f1 = makeMovingBlockFrame(W, H, 12, 12, 8);
        engine.submitFrame(f0, W, H, 1_000_000_000L);
        FrameGenTelemetry t = engine.submitFrame(f1, W, H, 1_033_333_333L);

        assertEquals(FrameGenState.IDLE, t.getState());
        assertEquals(0.0, t.getGeneratedFps(), 1e-6);
        assertEquals(2, presented.size());
        assertFalse(presented.get(0).isSynthesized());
        assertFalse(presented.get(1).isSynthesized());
    }

    @Test
    public void separatesAllFiveFpsMetricsHonestlyUnderDuplicatedCaptureStream() {
        // Simulate a 30 FPS game captured at 60 Hz (every 2nd captured frame is a duplicate)
        // running on a 120 Hz physical panel.
        List<FrameGenerationEngine.PresentedFrame> presented = new ArrayList<>();
        // Use real PyramidalOpticalFlowSynthesizer with deterministic 2.0ms timing so CI
        // cold-JIT / host CPU jitter never perturbs synthetic-timestamp pacing math.
        PyramidalOpticalFlowSynthesizer realFlow = new PyramidalOpticalFlowSynthesizer();
        FrameSynthesisBackend deterministicTimedRealFlow = req -> {
            FrameSynthesisBackend.SynthesisOutcome out = realFlow.synthesizeIntermediate(req);
            return new FrameSynthesisBackend.SynthesisOutcome(
                    out.isSuccess(),
                    out.isSynthesized(),
                    out.isSceneCutDetected(),
                    out.isDuplicateFrameDetected(),
                    out.getOutputRgba(),
                    out.getOcclusionRatio(),
                    out.getHistogramDistance(),
                    out.getMeanFrameDiff(),
                    out.getMeanFlowMagnitude(),
                    2.0,
                    out.isSimpleLinearBlend(),
                    out.getReason());
        };
        FrameGenerationEngine engine = FrameGenerationEngine.builder()
                .synthesisBackend(deterministicTimedRealFlow)
                .presentationSink(presented::add)
                .initialDisplayHz(120.0)
                .build();

        FrameGenConfig cfg = FrameGenConfig.builder()
                .enabled(true)
                .maxAddedLatencyMs(80.0)
                .maxPacingJitterMs(10.0)
                .build();
        engine.start(cfg);
        engine.reportDisplayHz(120.0);

        long tNs = 1_000_000_000L;
        long captureIntervalNs = 16_666_667L; // 60 Hz capture
        int blockX = 4;
        byte[] currentUnique = makeMovingBlockFrame(W, H, blockX, 12, 8);

        FrameGenTelemetry lastTelemetry = null;
        for (int step = 0; step < 12; step++) {
            if (step > 0 && step % 2 == 0) {
                blockX += 2;
                currentUnique = makeMovingBlockFrame(W, H, blockX, 12, 8);
            }
            lastTelemetry = engine.submitFrame(currentUnique, W, H, tNs);
            tNs += captureIntervalNs;
        }

        assertNotNull(lastTelemetry);
        assertFalse(lastTelemetry.isSimpleLinearBlend());
        // 1. displayHz strictly stays 120 Hz
        assertEquals(120.0, lastTelemetry.getDisplayHz(), 0.1);
        // 2. captureFps reflects 60 Hz raw capture arrivals
        assertEquals(60.0, lastTelemetry.getCaptureFps(), 2.0);
        // 3. sourceFps reflects 30 Hz unique content updates (duplicates excluded!)
        assertEquals(30.0, lastTelemetry.getSourceFps(), 2.0);
        // 4. generatedFps reflects ~30 Hz genuinely synthesized intermediate frames
        assertEquals(30.0, lastTelemetry.getGeneratedFps(), 3.0);
        // 5. presentedFps reflects combined original + synthesized cadence (~55-60 FPS)
        assertTrue(
                "presentedFps should exceed sourceFps when synthesizing 2x, got " + lastTelemetry.getPresentedFps(),
                lastTelemetry.getPresentedFps() > 48.0 && lastTelemetry.getPresentedFps() < 66.0);
        assertTrue(lastTelemetry.getDuplicateFrameCount() >= 5L);
    }

    @Test
    public void motionCompensatedSynthesisMovesSyntheticBlockToMidpointWithoutGhosting() {
        List<FrameGenerationEngine.PresentedFrame> presented = new ArrayList<>();
        FrameGenerationEngine engine = FrameGenerationEngine.builder()
                .synthesisBackend(new PyramidalOpticalFlowSynthesizer(4, 6))
                .presentationSink(presented::add)
                .initialDisplayHz(120.0)
                .build();

        engine.start(FrameGenConfig.builder()
                .enabled(true)
                .maxAddedLatencyMs(500.0)
                .build());

        // Block moves +8 px horizontally: x = [8..16) -> x = [16..24) (zero spatial overlap!).
        // Simple linear alpha blend would leave BOTH [8..16) and [16..24) at ~128 grey and would
        // NEVER place a bright solid block at the midpoint [12..20)!
        byte[] prev = makeMovingBlockFrame(W, H, 8, 12, 8);
        byte[] curr = makeMovingBlockFrame(W, H, 16, 12, 8);

        engine.submitFrame(prev, W, H, 1_000_000_000L);
        FrameGenTelemetry tel = engine.submitFrame(curr, W, H, 1_033_333_333L);

        assertEquals(FrameGenState.RUNNING, tel.getState());
        assertFalse(tel.isSimpleLinearBlend());
        assertEquals(3, presented.size());
        FrameGenerationEngine.PresentedFrame inter = presented.get(1);
        assertTrue(inter.isSynthesized());
        assertEquals(0.5f, inter.getAlpha(), 1e-4f);

        // Verify the bright block moved into the true midpoint core [13..19, 13..19]
        double midpointCoreLuma = meanPatchLuma(inter.getRgbaBytes(), W, 13, 13, 19, 19);
        // Verify vacated prev-only strip [8..11] and unreached curr-only strip [21..24] stay dark!
        double vacatedPrevLuma = meanPatchLuma(inter.getRgbaBytes(), W, 8, 13, 11, 19);
        double unreachedCurrLuma = meanPatchLuma(inter.getRgbaBytes(), W, 21, 13, 24, 19);

        assertTrue(
                "Expected bright motion-compensated block at midpoint (> 180), got " + midpointCoreLuma,
                midpointCoreLuma > 180.0);
        assertTrue(
                "Expected vacated prev region to remain dark background (< 75), got " + vacatedPrevLuma,
                vacatedPrevLuma < 75.0);
        assertTrue(
                "Expected unreached curr region to remain dark background (< 75), got " + unreachedCurrLuma,
                unreachedCurrLuma < 75.0);
    }

    @Test
    public void sceneCutImmediatelyBypassesInterpolationWithZeroGhostedBlend() {
        List<FrameGenerationEngine.PresentedFrame> presented = new ArrayList<>();
        FrameGenerationEngine engine = FrameGenerationEngine.builder()
                .presentationSink(presented::add)
                .build();

        engine.start(FrameGenConfig.builder()
                .enabled(true)
                .sceneCutThreshold(0.35f)
                .build());

        byte[] darkScene = makeSolidFrame(W, H, 20, 20, 25);
        byte[] brightCutScene = makeSolidFrame(W, H, 235, 230, 220);

        engine.submitFrame(darkScene, W, H, 1_000_000_000L);
        FrameGenTelemetry tel = engine.submitFrame(brightCutScene, W, H, 1_033_333_333L);

        assertEquals(FrameGenState.BYPASS_SCENE_CUT, tel.getState());
        assertEquals(1L, tel.getSceneCutCount());
        assertEquals(0.0, tel.getGeneratedFps(), 1e-6);

        // Only 2 frames emitted (frame 0 original + frame 1 clean cut bypass; NO ghosted blend!)
        assertEquals(2, presented.size());
        FrameGenerationEngine.PresentedFrame cutOutput = presented.get(1);
        assertFalse(cutOutput.isSynthesized());
        assertTrue(cutOutput.isSceneCutBypass());
        assertArrayEquals(brightCutScene, cutOutput.getRgbaBytes());
    }

    @Test
    public void duplicateFramesSkipRedundantSynthesis() {
        List<FrameGenerationEngine.PresentedFrame> presented = new ArrayList<>();
        FrameGenerationEngine engine = FrameGenerationEngine.builder()
                .presentationSink(presented::add)
                .build();

        engine.start(FrameGenConfig.builder()
                .enabled(true)
                .duplicateDiffThreshold(0.004f)
                .build());

        byte[] frame = makeMovingBlockFrame(W, H, 10, 10, 8);
        engine.submitFrame(frame, W, H, 1_000_000_000L);
        FrameGenTelemetry t1 = engine.submitFrame(Arrays.copyOf(frame, frame.length), W, H, 1_016_666_667L);
        FrameGenTelemetry t2 = engine.submitFrame(Arrays.copyOf(frame, frame.length), W, H, 1_033_333_333L);

        assertEquals(FrameGenState.BYPASS_DUPLICATE, t1.getState());
        assertEquals(FrameGenState.BYPASS_DUPLICATE, t2.getState());
        assertEquals(2L, t2.getDuplicateFrameCount());
        assertEquals(0.0, t2.getGeneratedFps(), 1e-6);
        for (FrameGenerationEngine.PresentedFrame pf : presented) {
            assertFalse(pf.isSynthesized());
        }
    }

    @Test
    public void autoDisablesWhenAddedLatencyExceedsBudget() {
        FrameSynthesisBackend slowBackend = request -> new FrameSynthesisBackend.SynthesisOutcome(
                true, true, false, false,
                Arrays.copyOf(request.getCurrRgba(), request.getCurrRgba().length),
                0.05, 0.05, 0.05, 2.0,
                42.5, // Exceeds 25ms maxAddedLatencyMs!
                false, "slow_flow");

        FrameGenerationEngine engine = FrameGenerationEngine.builder()
                .synthesisBackend(slowBackend)
                .build();

        engine.start(FrameGenConfig.builder()
                .enabled(true)
                .maxAddedLatencyMs(25.0)
                .build());

        byte[] f0 = makeMovingBlockFrame(W, H, 6, 12, 8);
        byte[] f1 = makeMovingBlockFrame(W, H, 10, 12, 8);
        engine.submitFrame(f0, W, H, 1_000_000_000L);
        FrameGenTelemetry tel = engine.submitFrame(f1, W, H, 1_033_333_333L);

        assertEquals(FrameGenState.AUTO_DISABLED_LATENCY, tel.getState());
        assertTrue(tel.getState().isAutoDisabled());
        assertTrue(tel.getAddedLatencyMs() > 25.0);
        assertTrue(tel.getLastDisableReason().contains("added_latency_exceeded"));
    }

    @Test
    public void autoDisablesWhenPacingJitterIsUnstable() {
        FrameSynthesisBackend fastBackend = request -> new FrameSynthesisBackend.SynthesisOutcome(
                true, true, false, false,
                Arrays.copyOf(request.getCurrRgba(), request.getCurrRgba().length),
                0.02, 0.02, 0.04, 1.5,
                2.0,
                false, "ok");

        FrameGenerationEngine engine = FrameGenerationEngine.builder()
                .synthesisBackend(fastBackend)
                .build();

        engine.start(FrameGenConfig.builder()
                .enabled(true)
                .maxAddedLatencyMs(100.0)
                .maxPacingJitterMs(4.0)
                .maxJitterBreaches(2)
                .build());

        byte[] f0 = makeMovingBlockFrame(W, H, 4, 10, 8);
        byte[] f1 = makeMovingBlockFrame(W, H, 6, 10, 8);
        byte[] f2 = makeMovingBlockFrame(W, H, 8, 10, 8);
        byte[] f3 = makeMovingBlockFrame(W, H, 10, 10, 8);

        // Establish 33.3ms baseline, then inject massive 18ms cadence swings!
        engine.submitFrame(f0, W, H, 1_000_000_000L);
        engine.submitFrame(f1, W, H, 1_033_333_333L);
        engine.submitFrame(f2, W, H, 1_085_000_000L); // +51.6ms (+18.3ms jitter breach #1)
        FrameGenTelemetry tel = engine.submitFrame(f3, W, H, 1_103_000_000L); // +18.0ms (breach #2)

        assertEquals(FrameGenState.AUTO_DISABLED_JITTER, tel.getState());
        assertTrue(tel.getPacingJitterMs() > 4.0);
        assertTrue(tel.getLastDisableReason().contains("pacing_jitter_exceeded"));
    }

    @Test
    public void autoDisablesOnConsecutiveFlowFailuresAndRejectsSimpleLinearBlend() {
        // Backend attempts to pass off simple linear alpha blending as FrameGen — MUST be rejected!
        FrameSynthesisBackend deceptiveLinearBlendBackend = request ->
                new FrameSynthesisBackend.SynthesisOutcome(
                        true, true, false, false,
                        Arrays.copyOf(request.getCurrRgba(), request.getCurrRgba().length),
                        0.0, 0.01, 0.05, 0.0,
                        1.0,
                        true, // DECEPTIVE SIMPLE LINEAR BLEND!
                        "fake_linear_blend");

        FrameGenerationEngine engine = FrameGenerationEngine.builder()
                .synthesisBackend(deceptiveLinearBlendBackend)
                .build();

        engine.start(FrameGenConfig.builder()
                .enabled(true)
                .maxConsecutiveFlowFailures(3)
                .build());

        byte[] f0 = makeMovingBlockFrame(W, H, 4, 10, 8);
        byte[] f1 = makeMovingBlockFrame(W, H, 6, 10, 8);
        byte[] f2 = makeMovingBlockFrame(W, H, 8, 10, 8);
        byte[] f3 = makeMovingBlockFrame(W, H, 10, 10, 8);

        engine.submitFrame(f0, W, H, 1_000_000_000L);
        engine.submitFrame(f1, W, H, 1_033_333_333L);
        engine.submitFrame(f2, W, H, 1_066_666_666L);
        FrameGenTelemetry tel = engine.submitFrame(f3, W, H, 1_100_000_000L);

        assertEquals(FrameGenState.AUTO_DISABLED_FLOW_FAILURE, tel.getState());
        assertEquals(3L, tel.getFlowFailureCount());
        assertFalse(tel.isSimpleLinearBlend());
        assertEquals(0.0, tel.getGeneratedFps(), 1e-6);
        assertTrue(tel.getLastDisableReason().contains("rejected_simple_linear_blend"));
    }

    @Test
    public void autoDisablesWhenThermalStatusReachesLimit() {
        FrameGenerationEngine engine = FrameGenerationEngine.builder().build();
        engine.start(FrameGenConfig.builder()
                .enabled(true)
                .maxThermalStatus(FrameGenConfig.THERMAL_STATUS_SEVERE)
                .build());

        FrameGenTelemetry moderate = engine.reportThermalStatus(FrameGenConfig.THERMAL_STATUS_MODERATE);
        assertEquals(FrameGenState.RUNNING, moderate.getState());

        FrameGenTelemetry severe = engine.reportThermalStatus(FrameGenConfig.THERMAL_STATUS_SEVERE);
        assertEquals(FrameGenState.AUTO_DISABLED_THERMAL, severe.getState());
        assertEquals(FrameGenConfig.THERMAL_STATUS_SEVERE, severe.getThermalStatus());
        assertTrue(severe.getLastDisableReason().contains("thermal_limit_reached"));
    }

    @Test
    public void faultIsolationPreventsFrameGenCrashFromAffectingIndependentEngines() {
        AtomicInteger independentRefreshTicks = new AtomicInteger(0);
        AtomicInteger independentSrTicks = new AtomicInteger(0);
        AtomicBoolean listenerThrew = new AtomicBoolean(false);

        FrameSynthesisBackend crashingBackend = request -> {
            throw new IllegalStateException("Simulated native optical-flow crash");
        };
        FrameGenerationEngine.FramePresentationSink crashingSink = frame -> {
            throw new RuntimeException("Simulated overlay surface disconnect");
        };
        FrameGenerationEngine.StateListener crashingListener = (prev, curr, telemetry) -> {
            listenerThrew.set(true);
            throw new RuntimeException("Simulated observer crash");
        };

        FrameGenerationEngine engine = FrameGenerationEngine.builder()
                .synthesisBackend(crashingBackend)
                .presentationSink(crashingSink)
                .stateListener(crashingListener)
                .build();

        engine.start(FrameGenConfig.builder()
                .enabled(true)
                .maxConsecutiveFlowFailures(2)
                .build());

        byte[] f0 = makeMovingBlockFrame(W, H, 4, 10, 8);
        byte[] f1 = makeMovingBlockFrame(W, H, 8, 10, 8);
        byte[] f2 = makeMovingBlockFrame(W, H, 12, 10, 8);

        // Simulate interleaved main loop with independent RefreshRate & SuperResolution engines:
        // FrameGen exceptions must NEVER escape or halt sibling engines.
        long ts = 1_000_000_000L;
        for (byte[] frame : new byte[][]{f0, f1, f2}) {
            independentRefreshTicks.incrementAndGet();
            engine.submitFrame(frame, W, H, ts);
            independentSrTicks.incrementAndGet();
            ts += 33_333_333L;
        }

        assertTrue(listenerThrew.get());
        assertEquals(3, independentRefreshTicks.get());
        assertEquals(3, independentSrTicks.get());
        assertEquals(FrameGenState.AUTO_DISABLED_FLOW_FAILURE, engine.getState());
        assertEquals(2L, engine.getTelemetry().getFlowFailureCount());

        // Safe stop & release even after failures
        engine.stop();
        engine.release();
        assertEquals(FrameGenState.IDLE, engine.getState());
    }
}
