package com.hzlock.coloros.nativegfx;

/**
 * Null-safe, crash-safe JNI bridge for SmoothNya's benchmark-gated lightweight neural
 * super-resolution runtime (FSRCNN, ESPCN, FSRCNNX — 2x luma PixelShuffle + bicubic chroma).
 *
 * <p>Supports optional upstream Tencent {@code ncnn} (BSD-3-Clause, Vulkan FP16) when built with
 * {@code -DSMOOTHNYA_NCNN_DIR=<path>}, plus a self-contained C++17 neural convolution/pixel-shuffle
 * runtime. Degrades safely on host JVMs where {@code libsmoothnya_gfx.so} is absent.
 */
public final class NativeNeuralSrBridge {

    public static final int MIN_SOURCE_DIM = 16;
    public static final int MAX_SOURCE_DIM = 2048;
    public static final int MIN_THREADS = 1;
    public static final int MAX_THREADS = 8;

    public static final int STATUS_OK = 0;
    public static final int STATUS_ERR_INVALID_ARGS = -1;
    public static final int STATUS_ERR_NOT_INITIALIZED = -2;
    public static final int STATUS_ERR_BENCHMARK_GATE_BLOCKED = -3;
    public static final int STATUS_ERR_EXEC_FAILED = -4;
    public static final int STATUS_ERR_NATIVE_UNAVAILABLE = -5;

    public enum Topology {
        FSRCNN_2X(0, "FSRCNN-2x"),
        ESPCN_2X(1, "ESPCN-2x"),
        FSRCNNX_2X(2, "FSRCNNX-2x");

        public final int id;
        public final String displayName;

        Topology(int id, String displayName) {
            this.id = id;
            this.displayName = displayName;
        }

        public static Topology fromId(int id) {
            for (Topology t : values()) {
                if (t.id == id) {
                    return t;
                }
            }
            return FSRCNN_2X;
        }
    }

    public static final class NeuralBenchmarkReport {
        public final boolean nativeExecuted;
        public final boolean ncnnLinked;
        public final boolean usesNcnnVulkan;
        public final Topology topology;
        public final int srcWidth;
        public final int srcHeight;
        public final int dstWidth;
        public final int dstHeight;
        public final double measuredMs;
        public final double targetBudgetMs;
        public final boolean gatePassed;
        public final boolean validOutput;
        public final int nanInfCount;
        public final double edgeContrastGain;
        public final String reason;

        public NeuralBenchmarkReport(
                boolean nativeExecuted,
                boolean ncnnLinked,
                boolean usesNcnnVulkan,
                Topology topology,
                int srcWidth,
                int srcHeight,
                int dstWidth,
                int dstHeight,
                double measuredMs,
                double targetBudgetMs,
                boolean gatePassed,
                boolean validOutput,
                int nanInfCount,
                double edgeContrastGain,
                String reason) {
            this.nativeExecuted = nativeExecuted;
            this.ncnnLinked = ncnnLinked;
            this.usesNcnnVulkan = usesNcnnVulkan;
            this.topology = topology != null ? topology : Topology.FSRCNN_2X;
            this.srcWidth = srcWidth;
            this.srcHeight = srcHeight;
            this.dstWidth = dstWidth;
            this.dstHeight = dstHeight;
            this.measuredMs = measuredMs;
            this.targetBudgetMs = targetBudgetMs;
            this.gatePassed = gatePassed;
            this.validOutput = validOutput;
            this.nanInfCount = nanInfCount;
            this.edgeContrastGain = edgeContrastGain;
            this.reason = reason != null ? reason : "";
        }

        public static NeuralBenchmarkReport unavailable(
                Topology topology, double targetBudgetMs, String reason) {
            return new NeuralBenchmarkReport(
                    false,
                    false,
                    false,
                    topology,
                    0,
                    0,
                    0,
                    0,
                    0.0,
                    sanitizeBudgetMs(targetBudgetMs),
                    false,
                    false,
                    0,
                    0.0,
                    reason);
        }
    }

    private NativeNeuralSrBridge() {}

    public static boolean isNativeLoaded() {
        return NativeGfxBridge.isNativeLoaded();
    }

    public static boolean isNcnnLinked() {
        if (!isNativeLoaded()) {
            return false;
        }
        try {
            return nativeIsNcnnLinked();
        } catch (Throwable t) {
            return false;
        }
    }

    public static int clampSourceDimension(int dim) {
        if (dim < MIN_SOURCE_DIM) {
            return MIN_SOURCE_DIM;
        }
        return Math.min(dim, MAX_SOURCE_DIM);
    }

    public static int clampThreads(int threads) {
        if (threads < MIN_THREADS) {
            return MIN_THREADS;
        }
        return Math.min(threads, MAX_THREADS);
    }

    public static double sanitizeBudgetMs(double budgetMs) {
        if (!Double.isFinite(budgetMs) || budgetMs <= 0.0) {
            return 8.0;
        }
        return Math.min(budgetMs, 1000.0);
    }

    /**
     * Strict benchmark gate predicate mirrored in native C++17: refuses to enable neural SR if
     * measured inference latency exceeds target budget, is non-finite/non-positive, output is
     * invalid, or any NaN/Inf occurred.
     */
    public static boolean evaluateBenchmarkGate(
            double measuredMs, double targetBudgetMs, boolean validOutput, int nanInfCount) {
        if (!validOutput || nanInfCount > 0) {
            return false;
        }
        if (!Double.isFinite(measuredMs) || !Double.isFinite(targetBudgetMs)) {
            return false;
        }
        if (measuredMs <= 0.0 || targetBudgetMs <= 0.0) {
            return false;
        }
        return measuredMs <= targetBudgetMs;
    }

    public static long createSession(
            Topology topology,
            boolean useVulkan,
            boolean useFp16,
            boolean enforceBenchmarkGate,
            double targetBudgetMs,
            int numThreads) {
        if (!isNativeLoaded()) {
            return 0L;
        }
        Topology safeTopo = topology != null ? topology : Topology.FSRCNN_2X;
        try {
            return nativeCreateSession(
                    safeTopo.id,
                    useVulkan,
                    useFp16,
                    enforceBenchmarkGate,
                    sanitizeBudgetMs(targetBudgetMs),
                    clampThreads(numThreads));
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static boolean loadWeights(long handle, String weightsPath, String paramPath) {
        if (!isNativeLoaded() || handle == 0L || weightsPath == null || weightsPath.isEmpty()) {
            return false;
        }
        try {
            return nativeLoadWeights(handle, weightsPath, paramPath != null ? paramPath : "");
        } catch (Throwable t) {
            return false;
        }
    }

    public static NeuralBenchmarkReport benchmarkModel(
            long handle,
            Topology topology,
            int srcW,
            int srcH,
            double targetBudgetMs,
            int warmupRuns,
            int measureRuns) {
        double safeBudget = sanitizeBudgetMs(targetBudgetMs);
        if (!isNativeLoaded()) {
            return NeuralBenchmarkReport.unavailable(
                    topology, safeBudget, "native_library_unavailable");
        }
        if (handle == 0L) {
            return NeuralBenchmarkReport.unavailable(
                    topology, safeBudget, "invalid_session_handle");
        }
        int clampedW = clampSourceDimension(srcW);
        int clampedH = clampSourceDimension(srcH);
        int safeWarmup = Math.max(0, Math.min(5, warmupRuns));
        int safeRuns = Math.max(1, Math.min(15, measureRuns));
        try {
            double[] raw = nativeBenchmarkModel(
                    handle, clampedW, clampedH, safeBudget, safeWarmup, safeRuns);
            if (raw == null || raw.length < 11) {
                return NeuralBenchmarkReport.unavailable(
                        topology, safeBudget, "native_benchmark_returned_null");
            }
            double measuredMs = raw[0];
            boolean validOut = raw[2] >= 0.5;
            int nanInf = (int) Math.round(raw[3]);
            boolean gate = (raw[1] >= 0.5)
                    && evaluateBenchmarkGate(measuredMs, safeBudget, validOut, nanInf);
            String reason = gate
                    ? "benchmark_gate_passed"
                    : (validOut ? "benchmark_exceeded_target_budget" : "benchmark_invalid_output");
            return new NeuralBenchmarkReport(
                    true,
                    raw[4] >= 0.5,
                    raw[5] >= 0.5,
                    topology,
                    (int) Math.round(raw[6]),
                    (int) Math.round(raw[7]),
                    (int) Math.round(raw[8]),
                    (int) Math.round(raw[9]),
                    measuredMs,
                    safeBudget,
                    gate,
                    validOut,
                    nanInf,
                    raw[10],
                    reason);
        } catch (Throwable t) {
            return NeuralBenchmarkReport.unavailable(
                    topology, safeBudget, "benchmark_exception:" + t.getMessage());
        }
    }

    public static int upscaleRgba8(
            long handle,
            byte[] srcRgba,
            int srcW,
            int srcH,
            byte[] dstRgba,
            int dstW,
            int dstH) {
        if (!isNativeLoaded()) {
            return STATUS_ERR_NATIVE_UNAVAILABLE;
        }
        if (handle == 0L || srcRgba == null || dstRgba == null) {
            return STATUS_ERR_INVALID_ARGS;
        }
        if (srcW < MIN_SOURCE_DIM || srcH < MIN_SOURCE_DIM
                || srcW > MAX_SOURCE_DIM || srcH > MAX_SOURCE_DIM
                || dstW != srcW * 2 || dstH != srcH * 2) {
            return STATUS_ERR_INVALID_ARGS;
        }
        long expectedSrc = (long) srcW * (long) srcH * 4L;
        long expectedDst = (long) dstW * (long) dstH * 4L;
        if (srcRgba.length < expectedSrc || dstRgba.length < expectedDst) {
            return STATUS_ERR_INVALID_ARGS;
        }
        try {
            return nativeUpscaleRgba8(handle, srcRgba, srcW, srcH, dstRgba, dstW, dstH);
        } catch (Throwable t) {
            return STATUS_ERR_EXEC_FAILED;
        }
    }

    public static String getBackendName(long handle) {
        if (!isNativeLoaded() || handle == 0L) {
            return "unavailable";
        }
        try {
            String name = nativeGetBackendName(handle);
            return name != null ? name : "unavailable";
        } catch (Throwable t) {
            return "unavailable";
        }
    }

    public static String getLastError(long handle) {
        if (!isNativeLoaded()) {
            return "native_library_unavailable";
        }
        if (handle == 0L) {
            return "invalid_handle";
        }
        try {
            String err = nativeGetLastError(handle);
            return err != null ? err : "";
        } catch (Throwable t) {
            return "error_query_failed";
        }
    }

    public static void releaseSession(long handle) {
        if (!isNativeLoaded() || handle == 0L) {
            return;
        }
        try {
            nativeReleaseSession(handle);
        } catch (Throwable ignored) {
            // Safe native teardown.
        }
    }

    private static native boolean nativeIsNcnnLinked();
    private static native long nativeCreateSession(
            int topologyId,
            boolean useVulkan,
            boolean useFp16,
            boolean enforceBenchmarkGate,
            double targetBudgetMs,
            int numThreads);
    private static native boolean nativeLoadWeights(long handle, String weightsPath, String paramPath);
    private static native double[] nativeBenchmarkModel(
            long handle, int srcW, int srcH, double targetBudgetMs, int warmupRuns, int measureRuns);
    private static native int nativeUpscaleRgba8(
            long handle, byte[] srcRgba, int srcW, int srcH, byte[] dstRgba, int dstW, int dstH);
    private static native String nativeGetBackendName(long handle);
    private static native String nativeGetLastError(long handle);
    private static native void nativeReleaseSession(long handle);
}
