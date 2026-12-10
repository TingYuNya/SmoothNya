package com.hzlock.coloros.nativegfx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NativeGfxConfigTest {

    private static final float EPS = 1e-5f;

    @Test
    public void configClampsSharpnessAndDimensionsSafely() {
        NativeSrConfig low = new NativeSrConfig.Builder()
                .setAlgorithm(null)
                .setBackendPreference(null)
                .setSourceSize(-100, 4)
                .setTargetSize(99999, 0)
                .setSharpness(-3.5f)
                .build();

        assertEquals(NativeSrConfig.Algorithm.FSR1, low.algorithm);
        assertEquals(NativeSrConfig.BackendPreference.AUTO_VULKAN_WITH_GLES_FALLBACK, low.backendPreference);
        assertEquals(NativeSrConfig.MIN_DIMENSION, low.srcWidth);
        assertEquals(NativeSrConfig.MIN_DIMENSION, low.srcHeight);
        assertEquals(NativeSrConfig.MAX_DIMENSION, low.dstWidth);
        assertEquals(NativeSrConfig.MIN_DIMENSION, low.dstHeight);
        assertEquals(0.0f, low.sharpness, EPS);

        NativeSrConfig nanAndHigh = new NativeSrConfig.Builder()
                .setSharpness(Float.NaN)
                .build();
        assertEquals(0.0f, nanAndHigh.sharpness, EPS);

        NativeSrConfig overOne = new NativeSrConfig.Builder()
                .setSharpness(4.2f)
                .build();
        assertEquals(1.0f, overOne.sharpness, EPS);
    }

    @Test
    public void presetScalingMathMatchesFsr1RatiosAndEvenAlignment() {
        int[] ultra = NativeSrConfig.computeRenderDimensions(
                2400, 1080, NativeSrConfig.QualityPreset.ULTRA_QUALITY);
        assertEquals(0, ultra[0] % 2);
        assertEquals(0, ultra[1] % 2);
        assertEquals(1846, ultra[0]);
        assertEquals(832, ultra[1]);

        int[] quality = NativeSrConfig.computeRenderDimensions(
                2400, 1080, NativeSrConfig.QualityPreset.QUALITY);
        assertEquals(1600, quality[0]);
        assertEquals(720, quality[1]);

        int[] balanced = NativeSrConfig.computeRenderDimensions(
                1920, 1080, NativeSrConfig.QualityPreset.BALANCED);
        assertEquals(0, balanced[0] % 2);
        assertEquals(0, balanced[1] % 2);
        assertEquals(1130, balanced[0]);
        assertEquals(636, balanced[1]);

        int[] perf = NativeSrConfig.computeRenderDimensions(
                2560, 1440, NativeSrConfig.QualityPreset.PERFORMANCE);
        assertEquals(1280, perf[0]);
        assertEquals(720, perf[1]);

        NativeSrConfig cfg = new NativeSrConfig.Builder()
                .applyPreset(2560, 1440, NativeSrConfig.QualityPreset.PERFORMANCE)
                .build();
        assertEquals(4.0f, cfg.getAreaScaleRatio(), 1e-3f);
    }

    @Test
    public void fsr1AndCasConstantsMatchExactAmdFormulas() {
        float[] fsr = NativeGfxBridge.computeFsr1Constants(1280, 720, 1280, 720, 2560, 1440, 0.2f);
        assertNotNull(fsr);
        assertEquals(20, fsr.length);
        // con0 = { inVp/out, 0.5*inVp/out - 0.5 }
        assertEquals(0.5f, fsr[0], EPS);
        assertEquals(0.5f, fsr[1], EPS);
        assertEquals(-0.25f, fsr[2], EPS);
        assertEquals(-0.25f, fsr[3], EPS);
        // con1 = { 1/inW, 1/inH, 1/inW, -1/inH }
        assertEquals(1.0f / 1280.0f, fsr[4], EPS);
        assertEquals(1.0f / 720.0f, fsr[5], EPS);
        assertEquals(1.0f / 1280.0f, fsr[6], EPS);
        assertEquals(-1.0f / 720.0f, fsr[7], EPS);
        // con3.y = 4/inH
        assertEquals(4.0f / 720.0f, fsr[13], EPS);
        // RCAS linearSharp = 2^(-0.2), limit = 0.1875
        assertEquals((float) Math.pow(2.0, -0.2), fsr[16], 1e-4f);
        assertEquals(0.1875f, fsr[17], EPS);
        assertEquals(0.2f, fsr[18], EPS);

        // RCAS stops clamped to [0, 2]
        assertEquals(1.0f, NativeSrConfig.computeFsr1RcasLinearSharpness(-5.0f), EPS);
        assertEquals(0.25f, NativeSrConfig.computeFsr1RcasLinearSharpness(9.0f), EPS);

        // CAS peak = -1 / lerp(8.0, 5.0, sharpness)
        float[] casMin = NativeGfxBridge.computeCasConstants(1280, 720, 1920, 1080, 0.0f);
        assertEquals(-0.125f, casMin[4], EPS);
        float[] casMax = NativeGfxBridge.computeCasConstants(1280, 720, 1920, 1080, 1.0f);
        assertEquals(-0.2f, casMax[4], EPS);
        float[] casMid = NativeGfxBridge.computeCasConstants(1280, 720, 1920, 1080, 0.5f);
        assertEquals(-1.0f / 6.5f, casMid[4], EPS);
    }

    @Test
    public void gpuVendorClassificationAndCapabilitiesWorkCleanly() {
        assertEquals(GpuCapabilities.Vendor.QUALCOMM_ADRENO,
                GpuCapabilities.classifyVendor(0x5143, ""));
        assertEquals(GpuCapabilities.Vendor.ARM_MALI,
                GpuCapabilities.classifyVendor(0x13B5, ""));
        assertEquals(GpuCapabilities.Vendor.IMAGINATION_POWERVR,
                GpuCapabilities.classifyVendor(0x1010, ""));
        assertEquals(GpuCapabilities.Vendor.SAMSUNG_XCLIPSE,
                GpuCapabilities.classifyVendor(0x144D, ""));
        assertEquals(GpuCapabilities.Vendor.AMD_XCLIPSE,
                GpuCapabilities.classifyVendor(0x1002, ""));

        // Renderer string fallback when PCI vendor ID is 0 (GLES-only path)
        assertEquals(GpuCapabilities.Vendor.ARM_MALI,
                GpuCapabilities.classifyVendor(0, "Immortalis-G720 MC12"));
        assertEquals(GpuCapabilities.Vendor.QUALCOMM_ADRENO,
                GpuCapabilities.classifyVendor(0, "Adreno (TM) 830"));
        assertEquals(GpuCapabilities.Vendor.SAMSUNG_XCLIPSE,
                GpuCapabilities.classifyVendor(0, "Samsung Xclipse 940"));

        // Verify fromNativeArrays decoding for a Mali GPU with wave-16 & Vulkan 1.1
        int[] ints = new int[]{
                (1 << 22) | (1 << 12) | 177, 1, 1, 177, 0x13B5, 0x9091, 100, 2,
                16, 2, 512, 8192, 3, 2, GpuCapabilities.Backend.VULKAN_COMPUTE.code
        };
        boolean[] flags = new boolean[]{
                true, true, true, true, true, true, false, false,
                true, true, true, true, true, true, true
        };
        String[] strings = new String[]{"Mali-G715", "Mali-G715", "ARM", ""};
        GpuCapabilities caps = GpuCapabilities.fromNativeArrays(ints, flags, strings);
        assertEquals(GpuCapabilities.Vendor.ARM_MALI, caps.vendor);
        assertTrue(caps.supportsVulkanSr());
        assertTrue(caps.supportsGlesSr());
        assertTrue(caps.supportsAnime4kSignedIntermediate());
        assertTrue(caps.hasMaliWave16Quirk);
        assertTrue(caps.disableVulkanMemoryModelQuirk);
        assertEquals(16, caps.subgroupSize);
    }

    @Test
    public void bridgeDegradesGracefullyWhenNativeLibraryIsAbsentOnHostJvm() {
        assertFalse(NativeGfxBridge.isNativeLoaded());
        assertEquals("unavailable", NativeGfxBridge.getVersion());
        assertFalse(NativeGfxBridge.isVulkanLoaderPresent());
        assertNotNull(NativeGfxBridge.getLoadError());

        GpuCapabilities caps = NativeGfxBridge.probeGpuCapabilities();
        assertNotNull(caps);
        assertFalse(caps.vulkanAvailable);
        assertFalse(caps.glesAvailable);
        assertEquals(GpuCapabilities.Backend.UNAVAILABLE, caps.recommendedBackend);
        assertFalse(caps.probeError.isEmpty());

        NativeSrConfig cfg = new NativeSrConfig.Builder().build();
        long handle = NativeGfxBridge.initPipeline(cfg, "/tmp");
        assertEquals(0L, handle);

        assertEquals(NativeGfxBridge.PROCESS_ERR_NATIVE_UNAVAILABLE,
                NativeGfxBridge.processHardwareBuffer(0L, null, null, 0L));
        assertFalse(NativeGfxBridge.updateConfig(0L, cfg));

        NativePipelineStats stats = NativeGfxBridge.getPipelineStats(0L);
        assertNotNull(stats);
        assertEquals(GpuCapabilities.Backend.UNAVAILABLE, stats.activeBackend);
        assertEquals(0.0, stats.getAhbCacheHitRate(), 1e-6);

        // Must never throw on zero handle / absent native lib.
        NativeGfxBridge.releasePipeline(0L);

        NativeGfxBridge.BenchmarkReport bench = NativeGfxBridge.runReferenceBenchmark(
                NativeSrConfig.Algorithm.FSR1, 64, 64, 128, 128, 0.8f);
        assertNotNull(bench);
        assertFalse(bench.nativeExecuted);
    }
}
