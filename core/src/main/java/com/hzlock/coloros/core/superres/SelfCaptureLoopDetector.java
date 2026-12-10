package com.hzlock.coloros.core.superres;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Objects;

/**
 * Self-capture feedback loop detector combining:
 * <ol>
 *   <li>Static display-ID &amp; overlay geometry collision checks (capturing the same display as
 *       an opaque full-screen overlay without API 34+ single-app isolation or capture exclusion).</li>
 *   <li>Runtime lightweight 8x8 quantized-luma FNV-1a perceptual frame-signature oscillation,
 *       Droste spatial recursion, and sharpening/clipping runaway detection.</li>
 * </ol>
 *
 * <p>Static/duplicate frames ({@code sig[t] == sig[t-1]}) are never misclassified as feedback
 * loops. When a loop is detected, the result recommends an automatic safe fallback mode
 * ({@link SrPresentationMode#EXTERNAL_DISPLAY}, {@link SrPresentationMode#FLOATING_PREVIEW}, or
 * {@link SrPresentationMode#NATIVE_BYPASS}).
 */
public final class SelfCaptureLoopDetector {

    public static final int GRID_DIM = 8;
    public static final int GRID_SIZE = GRID_DIM * GRID_DIM;
    public static final int FNV1A_OFFSET_BASIS = 0x811c9dc5;
    public static final int FNV1A_PRIME = 0x01000193;

    public static final int DEFAULT_OSCILLATION_THRESHOLD = 3;
    public static final int DEFAULT_DROSTE_RECURSION_THRESHOLD = 3;
    public static final int DEFAULT_DROSTE_MAD_THRESHOLD = 2;
    public static final int DEFAULT_RUNAWAY_THRESHOLD = 5;

    private static final int SIGNATURE_HISTORY_CAPACITY = 8;
    private static final int MIN_CONTRAST_RANGE_FOR_DROSTE = 6;
    private static final int RUNAWAY_CLIPPED_SAMPLE_FLOOR = 52; // >= 81% of 64 samples clipped

    public enum LoopCause {
        NONE,
        SAME_DISPLAY_FULL_OVERLAY_COLLISION,
        SIGNATURE_OSCILLATION,
        SPATIAL_RECURSION_DROSTE,
        CONTRAST_RUNAWAY
    }

    public static final class LoopDetectionResult {
        private final boolean loopDetected;
        private final LoopCause cause;
        private final SrPresentationMode recommendedFallbackMode;
        private final int frameSignature;
        private final String diagnosticReason;

        private LoopDetectionResult(
                boolean loopDetected,
                LoopCause cause,
                SrPresentationMode recommendedFallbackMode,
                int frameSignature,
                String diagnosticReason) {
            this.loopDetected = loopDetected;
            this.cause = Objects.requireNonNull(cause, "cause");
            this.recommendedFallbackMode = Objects.requireNonNull(
                    recommendedFallbackMode, "recommendedFallbackMode");
            this.frameSignature = frameSignature;
            this.diagnosticReason = diagnosticReason != null ? diagnosticReason : "";
        }

        public static LoopDetectionResult safe(int frameSignature, SrPresentationMode currentMode) {
            return new LoopDetectionResult(
                    false,
                    LoopCause.NONE,
                    currentMode != null ? currentMode : SrPresentationMode.NATIVE_BYPASS,
                    frameSignature,
                    "ok");
        }

        public static LoopDetectionResult detected(
                LoopCause cause,
                SrPresentationMode recommendedFallbackMode,
                int frameSignature,
                String diagnosticReason) {
            return new LoopDetectionResult(
                    true,
                    cause,
                    recommendedFallbackMode,
                    frameSignature,
                    diagnosticReason);
        }

        public boolean isLoopDetected() {
            return loopDetected;
        }

        public LoopCause getCause() {
            return cause;
        }

        public SrPresentationMode getRecommendedFallbackMode() {
            return recommendedFallbackMode;
        }

        public int getFrameSignature() {
            return frameSignature;
        }

        public String getDiagnosticReason() {
            return diagnosticReason;
        }

        @Override
        public String toString() {
            return "LoopDetectionResult{loopDetected=" + loopDetected
                    + ", cause=" + cause
                    + ", fallback=" + recommendedFallbackMode
                    + ", sig=0x" + Integer.toHexString(frameSignature)
                    + ", reason='" + diagnosticReason + "'}";
        }
    }

    private final int oscillationThreshold;
    private final int drosteThreshold;
    private final int drosteMadThreshold;
    private final int runawayThreshold;

    // Cached 8x8 byte offsets to avoid per-frame division/multiplication on steady capture size.
    private int cachedWidth = -1;
    private int cachedHeight = -1;
    private int cachedRowStride = -1;
    private int cachedPixelStride = -1;
    private final int[] cachedSampleOffsets = new int[GRID_SIZE];

    // Rolling signature history (most recent at index historyCount - 1, capped at CAPACITY).
    private final int[] signatureHistory = new int[SIGNATURE_HISTORY_CAPACITY];
    private int historyCount = 0;

    private int oscillationStreak = 0;
    private int drosteStreak = 0;
    private int runawayStreak = 0;
    private int previousClippedCount = -1;
    private int[] previousThumb4x4 = null;

    public SelfCaptureLoopDetector() {
        this(
                DEFAULT_OSCILLATION_THRESHOLD,
                DEFAULT_DROSTE_RECURSION_THRESHOLD,
                DEFAULT_DROSTE_MAD_THRESHOLD,
                DEFAULT_RUNAWAY_THRESHOLD);
    }

    public SelfCaptureLoopDetector(
            int oscillationThreshold,
            int drosteThreshold,
            int drosteMadThreshold,
            int runawayThreshold) {
        this.oscillationThreshold = Math.max(2, oscillationThreshold);
        this.drosteThreshold = Math.max(2, drosteThreshold);
        this.drosteMadThreshold = Math.max(0, drosteMadThreshold);
        this.runawayThreshold = Math.max(3, runawayThreshold);
    }

    /**
     * Clears rolling temporal history and cached sample offsets (call on session start/stop/resize).
     */
    public synchronized void reset() {
        Arrays.fill(signatureHistory, 0);
        historyCount = 0;
        oscillationStreak = 0;
        drosteStreak = 0;
        runawayStreak = 0;
        previousClippedCount = -1;
        previousThumb4x4 = null;
        cachedWidth = -1;
        cachedHeight = -1;
        cachedRowStride = -1;
        cachedPixelStride = -1;
    }

    /**
     * Static structural guard checking whether the capture target and presentation surface collide
     * on the same physical display as an opaque full-screen overlay without single-app capture
     * isolation.
     */
    public LoopDetectionResult checkDisplayCollision(
            int captureDisplayId,
            int presentDisplayId,
            SrPresentationMode presentationMode,
            boolean singleAppCaptureActive,
            boolean overlayExcludedFromCapture,
            boolean opaqueFullScreenOverlay,
            boolean hasExternalDisplay) {
        Objects.requireNonNull(presentationMode, "presentationMode");

        if (presentationMode == SrPresentationMode.NATIVE_BYPASS) {
            return LoopDetectionResult.safe(0, presentationMode);
        }

        boolean sameDisplay = (captureDisplayId == presentDisplayId);
        if (!sameDisplay) {
            return LoopDetectionResult.safe(0, presentationMode);
        }

        boolean modeCollisionRisk = presentationMode.isSameDisplayFullScreenCollisionRisk(
                captureDisplayId,
                presentDisplayId,
                singleAppCaptureActive,
                overlayExcludedFromCapture);

        boolean fullOverlayCollision = !singleAppCaptureActive
                && !overlayExcludedFromCapture
                && (opaqueFullScreenOverlay || modeCollisionRisk);

        if (fullOverlayCollision) {
            SrPresentationMode fallback = chooseSafeFallback(presentationMode, hasExternalDisplay, true);
            String reason = "same_display_full_overlay_collision: captureDisplay="
                    + captureDisplayId
                    + ", presentDisplay=" + presentDisplayId
                    + ", mode=" + presentationMode
                    + ", singleAppCapture=false; pausing and recommending " + fallback;
            return LoopDetectionResult.detected(
                    LoopCause.SAME_DISPLAY_FULL_OVERLAY_COLLISION,
                    fallback,
                    0,
                    reason);
        }

        return LoopDetectionResult.safe(0, presentationMode);
    }

    /**
     * Computes the 32-bit FNV-1a hash of a 64-entry quantized 8x8 luma grid (values clamped 0..63).
     */
    public static int computeLumaGridSignature(int[] lumaGrid64) {
        if (lumaGrid64 == null || lumaGrid64.length < GRID_SIZE) {
            throw new IllegalArgumentException("lumaGrid64 must contain at least 64 entries");
        }
        int hash = FNV1A_OFFSET_BASIS;
        for (int i = 0; i < GRID_SIZE; i++) {
            int quantized = Math.max(0, Math.min(63, lumaGrid64[i]));
            hash ^= (quantized & 0xFF);
            hash *= FNV1A_PRIME;
        }
        return hash;
    }

    /**
     * Extracts an 8x8 quantized luma grid ({@code (77*R + 150*G + 29*B) >> 10}, range 0..63) from
     * an RGBA_8888 byte array using cached sample offsets.
     */
    public synchronized int[] extractLumaGridFromRgba(
            byte[] rgbaBytes,
            int width,
            int height,
            int rowStride,
            int pixelStride) {
        if (rgbaBytes == null || width <= 0 || height <= 0 || pixelStride < 3) {
            throw new IllegalArgumentException("Invalid RGBA frame buffer parameters");
        }
        int effectiveRowStride = Math.max(rowStride, width * pixelStride);
        ensureCachedOffsets(width, height, effectiveRowStride, pixelStride);

        int[] grid = new int[GRID_SIZE];
        int limit = rgbaBytes.length;
        for (int i = 0; i < GRID_SIZE; i++) {
            int off = cachedSampleOffsets[i];
            if (off + 2 >= limit) {
                grid[i] = 0;
            } else {
                int r = rgbaBytes[off] & 0xFF;
                int g = rgbaBytes[off + 1] & 0xFF;
                int b = rgbaBytes[off + 2] & 0xFF;
                grid[i] = (77 * r + 150 * g + 29 * b) >> 10;
            }
        }
        return grid;
    }

    /**
     * Extracts an 8x8 quantized luma grid from a {@link ByteBuffer} without mutating its position.
     */
    public synchronized int[] extractLumaGridFromRgba(
            ByteBuffer rgbaBuffer,
            int width,
            int height,
            int rowStride,
            int pixelStride) {
        if (rgbaBuffer == null || width <= 0 || height <= 0 || pixelStride < 3) {
            throw new IllegalArgumentException("Invalid RGBA ByteBuffer parameters");
        }
        int effectiveRowStride = Math.max(rowStride, width * pixelStride);
        ensureCachedOffsets(width, height, effectiveRowStride, pixelStride);

        int[] grid = new int[GRID_SIZE];
        int base = rgbaBuffer.position();
        int limit = rgbaBuffer.limit();
        for (int i = 0; i < GRID_SIZE; i++) {
            int off = base + cachedSampleOffsets[i];
            if (off + 2 >= limit) {
                grid[i] = 0;
            } else {
                int r = rgbaBuffer.get(off) & 0xFF;
                int g = rgbaBuffer.get(off + 1) & 0xFF;
                int b = rgbaBuffer.get(off + 2) & 0xFF;
                grid[i] = (77 * r + 150 * g + 29 * b) >> 10;
            }
        }
        return grid;
    }

    /**
     * Analyzes an RGBA_8888 frame for perceptual self-capture oscillation, Droste spatial
     * recursion, or sharpening runaway.
     */
    public synchronized LoopDetectionResult analyzeRgbaFrame(
            byte[] rgbaBytes,
            int width,
            int height,
            int rowStride,
            int pixelStride,
            SrPresentationMode currentMode,
            boolean hasExternalDisplay) {
        int[] grid = extractLumaGridFromRgba(rgbaBytes, width, height, rowStride, pixelStride);
        return analyzeLumaGrid(grid, currentMode, hasExternalDisplay);
    }

    /**
     * Analyzes an 8x8 quantized luma grid (0..63) for perceptual feedback loops.
     */
    public synchronized LoopDetectionResult analyzeLumaGrid(
            int[] lumaGrid64,
            SrPresentationMode currentMode,
            boolean hasExternalDisplay) {
        int signature = computeLumaGridSignature(lumaGrid64);
        boolean isStaticDuplicate = (historyCount > 0 && signatureHistory[historyCount - 1] == signature);

        // Always update signature oscillation tracker first.
        LoopDetectionResult sigResult = updateSignatureHistoryAndDetect(
                signature, currentMode, hasExternalDisplay);
        if (sigResult.isLoopDetected()) {
            previousThumb4x4 = downsample8x8To4x4(lumaGrid64);
            previousClippedCount = countClippedSamples(lumaGrid64);
            return sigResult;
        }

        if (isStaticDuplicate) {
            // Identical frame = idle screen, NOT feedback recursion.
            drosteStreak = 0;
            runawayStreak = 0;
            previousThumb4x4 = downsample8x8To4x4(lumaGrid64);
            previousClippedCount = countClippedSamples(lumaGrid64);
            return LoopDetectionResult.safe(signature, currentMode);
        }

        int contrastRange = computeLumaRange(lumaGrid64);
        int[] currentThumb4x4 = downsample8x8To4x4(lumaGrid64);

        // 1. Droste hall-of-mirrors check: current inner 4x4 matches previous full-frame 4x4 thumbnail
        if (previousThumb4x4 != null && contrastRange >= MIN_CONTRAST_RANGE_FOR_DROSTE) {
            int innerMad = computeInner4x4Mad(lumaGrid64, previousThumb4x4);
            if (innerMad <= drosteMadThreshold) {
                drosteStreak++;
                if (drosteStreak >= drosteThreshold) {
                    previousThumb4x4 = currentThumb4x4;
                    SrPresentationMode fallback = chooseSafeFallback(currentMode, hasExternalDisplay, false);
                    return LoopDetectionResult.detected(
                            LoopCause.SPATIAL_RECURSION_DROSTE,
                            fallback,
                            signature,
                            "droste_spatial_recursion: inner 4x4 matched previous full-frame thumbnail "
                                    + "(MAD=" + innerMad + ", streak=" + drosteStreak + ")");
                }
            } else {
                drosteStreak = 0;
            }
        } else {
            drosteStreak = 0;
        }
        previousThumb4x4 = currentThumb4x4;

        // 2. Monotonic sharpening/gain clipping runaway check
        int clippedCount = countClippedSamples(lumaGrid64);
        if (previousClippedCount >= 0 && clippedCount > previousClippedCount) {
            runawayStreak++;
            if (runawayStreak >= runawayThreshold && clippedCount >= RUNAWAY_CLIPPED_SAMPLE_FLOOR) {
                previousClippedCount = clippedCount;
                SrPresentationMode fallback = chooseSafeFallback(currentMode, hasExternalDisplay, false);
                return LoopDetectionResult.detected(
                        LoopCause.CONTRAST_RUNAWAY,
                        fallback,
                        signature,
                        "contrast_clipping_runaway: clipped luma samples climbed monotonically to "
                                + clippedCount + "/64 over " + runawayStreak + " frames");
            }
        } else {
            runawayStreak = 0;
        }
        previousClippedCount = clippedCount;

        return LoopDetectionResult.safe(signature, currentMode);
    }

    /**
     * Analyzes a precomputed 32-bit FNV-1a perceptual signature for period-2 / period-3 feedback
     * oscillation. Static repeated signatures ({@code A -> A -> A}) are ignored as idle frames.
     */
    public synchronized LoopDetectionResult analyzeSignature(
            int signature,
            SrPresentationMode currentMode,
            boolean hasExternalDisplay) {
        return updateSignatureHistoryAndDetect(signature, currentMode, hasExternalDisplay);
    }

    private LoopDetectionResult updateSignatureHistoryAndDetect(
            int signature,
            SrPresentationMode currentMode,
            boolean hasExternalDisplay) {
        if (historyCount > 0 && signatureHistory[historyCount - 1] == signature) {
            // Static duplicate frame -> idle screen, reset oscillation streak.
            oscillationStreak = 0;
            return LoopDetectionResult.safe(signature, currentMode);
        }

        boolean period2Match = (historyCount >= 2
                && signature == signatureHistory[historyCount - 2]
                && signature != signatureHistory[historyCount - 1]);

        boolean period3Match = (historyCount >= 3
                && signature == signatureHistory[historyCount - 3]
                && signature != signatureHistory[historyCount - 1]
                && signature != signatureHistory[historyCount - 2]
                && signatureHistory[historyCount - 1] != signatureHistory[historyCount - 2]);

        pushSignature(signature);

        if (period2Match || period3Match) {
            oscillationStreak++;
            if (oscillationStreak >= oscillationThreshold) {
                SrPresentationMode fallback = chooseSafeFallback(currentMode, hasExternalDisplay, false);
                int period = period2Match ? 2 : 3;
                return LoopDetectionResult.detected(
                        LoopCause.SIGNATURE_OSCILLATION,
                        fallback,
                        signature,
                        "perceptual_signature_oscillation: period-" + period
                                + " FNV-1a feedback cycle detected (streak=" + oscillationStreak
                                + ", sig=0x" + Integer.toHexString(signature) + ")");
            }
        } else {
            oscillationStreak = 0;
        }

        return LoopDetectionResult.safe(signature, currentMode);
    }

    private void pushSignature(int signature) {
        if (historyCount < SIGNATURE_HISTORY_CAPACITY) {
            signatureHistory[historyCount++] = signature;
        } else {
            System.arraycopy(signatureHistory, 1, signatureHistory, 0, SIGNATURE_HISTORY_CAPACITY - 1);
            signatureHistory[SIGNATURE_HISTORY_CAPACITY - 1] = signature;
        }
    }

    private void ensureCachedOffsets(int width, int height, int rowStride, int pixelStride) {
        if (width == cachedWidth
                && height == cachedHeight
                && rowStride == cachedRowStride
                && pixelStride == cachedPixelStride) {
            return;
        }
        int idx = 0;
        for (int gy = 0; gy < GRID_DIM; gy++) {
            int y = ((gy * 2 + 1) * height) / (GRID_DIM * 2);
            if (y >= height) {
                y = height - 1;
            }
            int rowOffset = y * rowStride;
            for (int gx = 0; gx < GRID_DIM; gx++) {
                int x = ((gx * 2 + 1) * width) / (GRID_DIM * 2);
                if (x >= width) {
                    x = width - 1;
                }
                cachedSampleOffsets[idx++] = rowOffset + (x * pixelStride);
            }
        }
        cachedWidth = width;
        cachedHeight = height;
        cachedRowStride = rowStride;
        cachedPixelStride = pixelStride;
    }

    private static int[] downsample8x8To4x4(int[] grid8x8) {
        int[] thumb = new int[16];
        for (int ty = 0; ty < 4; ty++) {
            int sy = ty * 2;
            for (int tx = 0; tx < 4; tx++) {
                int sx = tx * 2;
                int sum = grid8x8[sy * GRID_DIM + sx]
                        + grid8x8[sy * GRID_DIM + sx + 1]
                        + grid8x8[(sy + 1) * GRID_DIM + sx]
                        + grid8x8[(sy + 1) * GRID_DIM + sx + 1];
                thumb[ty * 4 + tx] = (sum + 2) >> 2;
            }
        }
        return thumb;
    }

    private static int computeInner4x4Mad(int[] currentGrid8x8, int[] prevThumb4x4) {
        int totalAbsDiff = 0;
        for (int ty = 0; ty < 4; ty++) {
            int gy = ty + 2; // rows 2..5
            for (int tx = 0; tx < 4; tx++) {
                int gx = tx + 2; // cols 2..5
                int innerVal = currentGrid8x8[gy * GRID_DIM + gx];
                int prevVal = prevThumb4x4[ty * 4 + tx];
                totalAbsDiff += Math.abs(innerVal - prevVal);
            }
        }
        return totalAbsDiff / 16;
    }

    private static int computeLumaRange(int[] grid8x8) {
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (int i = 0; i < GRID_SIZE; i++) {
            int v = grid8x8[i];
            if (v < min) min = v;
            if (v > max) max = v;
        }
        return max - min;
    }

    private static int countClippedSamples(int[] grid8x8) {
        int clipped = 0;
        for (int i = 0; i < GRID_SIZE; i++) {
            int v = grid8x8[i];
            if (v <= 1 || v >= 62) {
                clipped++;
            }
        }
        return clipped;
    }

    private static SrPresentationMode chooseSafeFallback(
            SrPresentationMode currentMode,
            boolean hasExternalDisplay,
            boolean sameDisplayStaticCollision) {
        if (hasExternalDisplay && currentMode != SrPresentationMode.EXTERNAL_DISPLAY) {
            return SrPresentationMode.EXTERNAL_DISPLAY;
        }
        if (sameDisplayStaticCollision
                && (currentMode == SrPresentationMode.NON_INTERACTIVE_VIDEO
                || currentMode == SrPresentationMode.EXTERNAL_DISPLAY)) {
            return SrPresentationMode.FLOATING_PREVIEW;
        }
        if (currentMode == SrPresentationMode.NON_INTERACTIVE_VIDEO) {
            return SrPresentationMode.FLOATING_PREVIEW;
        }
        return SrPresentationMode.NATIVE_BYPASS;
    }
}
