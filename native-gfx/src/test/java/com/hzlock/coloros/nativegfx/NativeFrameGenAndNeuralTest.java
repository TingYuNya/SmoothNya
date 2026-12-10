package com.hzlock.coloros.nativegfx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NativeFrameGenAndNeuralTest {

    @Test
    public void neuralBenchmarkGateStrictlyEnforcesBudgetAndNumericalValidity() {
        // Valid execution within budget -> PASS
        assertTrue(NativeNeuralSrBridge.evaluateBenchmarkGate(4.2, 8.0, true, 0));
        assertTrue(NativeNeuralSrBridge.evaluateBenchmarkGate(8.0, 8.0, true, 0));

        // Exceeding frame budget -> REFUSE
        assertFalse(NativeNeuralSrBridge.evaluateBenchmarkGate(8.01, 8.0, true, 0));
        assertFalse(NativeNeuralSrBridge.evaluateBenchmarkGate(25.0, 16.6, true, 0));

        // Invalid output or any NaN/Inf -> REFUSE even if fast
        assertFalse(NativeNeuralSrBridge.evaluateBenchmarkGate(1.0, 8.0, false, 0));
        assertFalse(NativeNeuralSrBridge.evaluateBenchmarkGate(1.0, 8.0, true, 1));

        // Non-finite or non-positive timings/budgets -> REFUSE
        assertFalse(NativeNeuralSrBridge.evaluateBenchmarkGate(0.0, 8.0, true, 0));
        assertFalse(NativeNeuralSrBridge.evaluateBenchmarkGate(-1.0, 8.0, true, 0));
        assertFalse(NativeNeuralSrBridge.evaluateBenchmarkGate(Double.NaN, 8.0, true, 0));
        assertFalse(NativeNeuralSrBridge.evaluateBenchmarkGate(Double.POSITIVE_INFINITY, 8.0, true, 0));
        assertFalse(NativeNeuralSrBridge.evaluateBenchmarkGate(2.0, 0.0, true, 0));
        assertFalse(NativeNeuralSrBridge.evaluateBenchmarkGate(2.0, Double.NaN, true, 0));
    }

    @Test
    public void neuralBridgeClampsParametersAndDegradesGracefullyOnHostJvm() {
        assertEquals(NativeNeuralSrBridge.Topology.FSRCNN_2X, NativeNeuralSrBridge.Topology.fromId(0));
        assertEquals(NativeNeuralSrBridge.Topology.ESPCN_2X, NativeNeuralSrBridge.Topology.fromId(1));
        assertEquals(NativeNeuralSrBridge.Topology.FSRCNNX_2X, NativeNeuralSrBridge.Topology.fromId(2));
        assertEquals(NativeNeuralSrBridge.Topology.FSRCNN_2X, NativeNeuralSrBridge.Topology.fromId(999));

        assertEquals(NativeNeuralSrBridge.MIN_SOURCE_DIM, NativeNeuralSrBridge.clampSourceDimension(-10));
        assertEquals(NativeNeuralSrBridge.MAX_SOURCE_DIM, NativeNeuralSrBridge.clampSourceDimension(99999));
        assertEquals(NativeNeuralSrBridge.MIN_THREADS, NativeNeuralSrBridge.clampThreads(0));
        assertEquals(NativeNeuralSrBridge.MAX_THREADS, NativeNeuralSrBridge.clampThreads(64));
        assertEquals(8.0, NativeNeuralSrBridge.sanitizeBudgetMs(Double.NaN), 1e-6);
        assertEquals(8.0, NativeNeuralSrBridge.sanitizeBudgetMs(-5.0), 1e-6);

        // On host JVM, libsmoothnya_gfx.so is not loaded: must degrade cleanly with zero exceptions.
        assertFalse(NativeNeuralSrBridge.isNativeLoaded());
        assertFalse(NativeNeuralSrBridge.isNcnnLinked());

        long handle = NativeNeuralSrBridge.createSession(
                NativeNeuralSrBridge.Topology.FSRCNNX_2X, true, true, true, 8.0, 4);
        assertEquals(0L, handle);
        assertFalse(NativeNeuralSrBridge.loadWeights(handle, "/tmp/model.snn", ""));
        assertEquals("unavailable", NativeNeuralSrBridge.getBackendName(handle));
        assertEquals("native_library_unavailable", NativeNeuralSrBridge.getLastError(handle));

        NativeNeuralSrBridge.NeuralBenchmarkReport bench = NativeNeuralSrBridge.benchmarkModel(
                handle, NativeNeuralSrBridge.Topology.ESPCN_2X, 64, 64, 8.0, 1, 3);
        assertNotNull(bench);
        assertFalse(bench.nativeExecuted);
        assertFalse(bench.gatePassed);
        assertFalse(bench.validOutput);

        byte[] src = new byte[16 * 16 * 4];
        byte[] dst = new byte[32 * 32 * 4];
        assertEquals(
                NativeNeuralSrBridge.STATUS_ERR_NATIVE_UNAVAILABLE,
                NativeNeuralSrBridge.upscaleRgba8(handle, src, 16, 16, dst, 32, 32));

        NativeNeuralSrBridge.releaseSession(0L);
    }

    @Test
    public void frameGenBridgeClampsBoundsComputesSignatureAndExposesMaliSafeMetadata() {
        assertEquals(NativeFrameGenBridge.MIN_FRAME_DIM, NativeFrameGenBridge.clampDimension(2));
        assertEquals(NativeFrameGenBridge.MAX_FRAME_DIM, NativeFrameGenBridge.clampDimension(9999));
        assertEquals(NativeFrameGenBridge.MIN_BLOCK_SIZE, NativeFrameGenBridge.clampBlockSize(0));
        assertEquals(NativeFrameGenBridge.MAX_BLOCK_SIZE, NativeFrameGenBridge.clampBlockSize(64));
        assertEquals(NativeFrameGenBridge.MIN_SEARCH_RADIUS, NativeFrameGenBridge.clampSearchRadius(-3));
        assertEquals(NativeFrameGenBridge.MAX_SEARCH_RADIUS, NativeFrameGenBridge.clampSearchRadius(99));
        assertEquals(0.5f, NativeFrameGenBridge.clampAlpha(Float.NaN), 1e-6f);
        assertEquals(NativeFrameGenBridge.MIN_ALPHA, NativeFrameGenBridge.clampAlpha(0.0f), 1e-6f);
        assertEquals(NativeFrameGenBridge.MAX_ALPHA, NativeFrameGenBridge.clampAlpha(1.0f), 1e-6f);
        assertEquals(0.35f, NativeFrameGenBridge.clampSceneCutThreshold(Float.NaN), 1e-6f);
        assertEquals(0.004f, NativeFrameGenBridge.clampDuplicateDiffThreshold(Float.NaN), 1e-6f);
        assertEquals(1.5f, NativeFrameGenBridge.clampOcclusionThreshold(Float.NaN), 1e-6f);

        // Verify Mali subgroup-16-safe compute shader descriptor contract
        NativeFrameGenBridge.OpticalFlowGpuDescriptorMetadata meta =
                NativeFrameGenBridge.getMaliSafeShaderMetadata();
        assertNotNull(meta);
        assertTrue(meta.subgroupSizeAgnostic);
        assertTrue(meta.maliWave16Safe);
        assertFalse(meta.requiresVulkanMemoryModel);
        assertEquals(8, meta.workgroupSizeX);
        assertEquals(8, meta.workgroupSizeY);
        assertTrue(meta.maxSubgroupsPerWorkgroup >= 4);

        // Verify deterministic 8x8 FNV-1a luma signature fallback on host JVM
        byte[] dark = new byte[16 * 16 * 4];
        byte[] bright = new byte[16 * 16 * 4];
        for (int i = 0; i < bright.length; i += 4) {
            bright[i] = (byte) 220;
            bright[i + 1] = (byte) 210;
            bright[i + 2] = (byte) 200;
            bright[i + 3] = (byte) 255;
        }
        long sigDark1 = NativeFrameGenBridge.computeLumaSignature(dark, 16, 16);
        long sigDark2 = NativeFrameGenBridge.computeLumaSignature(dark, 16, 16);
        long sigBright = NativeFrameGenBridge.computeLumaSignature(bright, 16, 16);
        assertEquals(sigDark1, sigDark2);
        assertNotEquals(sigDark1, sigBright);
        assertEquals(0L, NativeFrameGenBridge.computeLumaSignature(null, 16, 16));
        assertEquals(0L, NativeFrameGenBridge.computeLumaSignature(new byte[4], 16, 16));

        // Verify graceful degradation on host JVM
        assertFalse(NativeFrameGenBridge.isNativeLoaded());
        long handle = NativeFrameGenBridge.createSession(64, 64, 4, 4, 0.35f, 0.004f, 1.5f);
        assertEquals(0L, handle);

        byte[] out = new byte[16 * 16 * 4];
        NativeFrameGenBridge.SynthesisReport report = NativeFrameGenBridge.synthesizeIntermediateRgba8(
                handle, dark, bright, out, 16, 16, 0.5f);
        assertNotNull(report);
        assertFalse(report.nativeExecuted);
        assertFalse(report.synthesized);
        assertFalse(report.isSimpleLinearBlend);
        assertEquals(NativeFrameGenBridge.STATUS_ERR_NATIVE_UNAVAILABLE, report.statusCode);

        NativeFrameGenBridge.releaseSession(0L);
    }
}
