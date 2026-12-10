package com.hzlock.coloros.core.framegen;

/**
 * Decoupled motion-compensated intermediate frame synthesizer contract consumed by
 * {@link FrameGenerationEngine}.
 *
 * <p>Allows {@code :core} to remain completely independent of Android JNI / {@code :native-gfx},
 * while {@code :app} can wire {@code NativeFrameGenBridge} or host tests can run
 * {@link PyramidalOpticalFlowSynthesizer} directly.
 */
public interface FrameSynthesisBackend {

    final class SynthesisRequest {
        private final byte[] prevRgba;
        private final byte[] currRgba;
        private final int width;
        private final int height;
        private final float alpha;
        private final float sceneCutThreshold;
        private final float duplicateDiffThreshold;
        private final float occlusionThreshold;

        public SynthesisRequest(
                byte[] prevRgba,
                byte[] currRgba,
                int width,
                int height,
                float alpha,
                float sceneCutThreshold,
                float duplicateDiffThreshold,
                float occlusionThreshold) {
            this.prevRgba = prevRgba;
            this.currRgba = currRgba;
            this.width = width;
            this.height = height;
            this.alpha = alpha;
            this.sceneCutThreshold = sceneCutThreshold;
            this.duplicateDiffThreshold = duplicateDiffThreshold;
            this.occlusionThreshold = occlusionThreshold;
        }

        public byte[] getPrevRgba() {
            return prevRgba;
        }

        public byte[] getCurrRgba() {
            return currRgba;
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }

        public float getAlpha() {
            return alpha;
        }

        public float getSceneCutThreshold() {
            return sceneCutThreshold;
        }

        public float getDuplicateDiffThreshold() {
            return duplicateDiffThreshold;
        }

        public float getOcclusionThreshold() {
            return occlusionThreshold;
        }
    }

    final class SynthesisOutcome {
        private final boolean success;
        private final boolean synthesized;
        private final boolean sceneCutDetected;
        private final boolean duplicateFrameDetected;
        private final byte[] outputRgba;
        private final double occlusionRatio;
        private final double histogramDistance;
        private final double meanFrameDiff;
        private final double meanFlowMagnitude;
        private final double synthesisTimeMs;
        private final boolean simpleLinearBlend;
        private final String reason;

        public SynthesisOutcome(
                boolean success,
                boolean synthesized,
                boolean sceneCutDetected,
                boolean duplicateFrameDetected,
                byte[] outputRgba,
                double occlusionRatio,
                double histogramDistance,
                double meanFrameDiff,
                double meanFlowMagnitude,
                double synthesisTimeMs,
                boolean simpleLinearBlend,
                String reason) {
            this.success = success;
            this.synthesized = synthesized;
            this.sceneCutDetected = sceneCutDetected;
            this.duplicateFrameDetected = duplicateFrameDetected;
            this.outputRgba = outputRgba;
            this.occlusionRatio = Double.isFinite(occlusionRatio)
                    ? Math.max(0.0, Math.min(1.0, occlusionRatio))
                    : 0.0;
            this.histogramDistance = Double.isFinite(histogramDistance)
                    ? Math.max(0.0, Math.min(1.0, histogramDistance))
                    : 0.0;
            this.meanFrameDiff = Double.isFinite(meanFrameDiff)
                    ? Math.max(0.0, Math.min(1.0, meanFrameDiff))
                    : 0.0;
            this.meanFlowMagnitude = Double.isFinite(meanFlowMagnitude)
                    ? Math.max(0.0, meanFlowMagnitude)
                    : 0.0;
            this.synthesisTimeMs = Double.isFinite(synthesisTimeMs)
                    ? Math.max(0.0, synthesisTimeMs)
                    : 0.0;
            this.simpleLinearBlend = simpleLinearBlend;
            this.reason = reason != null ? reason : "";
        }

        public static SynthesisOutcome failure(String reason, double elapsedMs) {
            return new SynthesisOutcome(
                    false, false, false, false, null,
                    0.0, 0.0, 0.0, 0.0, elapsedMs, false, reason);
        }

        public static SynthesisOutcome sceneCutBypass(
                byte[] originalCurrRgba,
                double histogramDistance,
                double meanFrameDiff,
                double elapsedMs) {
            return new SynthesisOutcome(
                    true, false, true, false, originalCurrRgba,
                    0.0, histogramDistance, meanFrameDiff, 0.0, elapsedMs, false,
                    "scene_cut_bypass");
        }

        public static SynthesisOutcome duplicateBypass(
                byte[] originalCurrRgba,
                double meanFrameDiff,
                double elapsedMs) {
            return new SynthesisOutcome(
                    true, false, false, true, originalCurrRgba,
                    0.0, 0.0, meanFrameDiff, 0.0, elapsedMs, false,
                    "duplicate_frame_bypass");
        }

        public boolean isSuccess() {
            return success;
        }

        public boolean isSynthesized() {
            return synthesized;
        }

        public boolean isSceneCutDetected() {
            return sceneCutDetected;
        }

        public boolean isDuplicateFrameDetected() {
            return duplicateFrameDetected;
        }

        public byte[] getOutputRgba() {
            return outputRgba;
        }

        public double getOcclusionRatio() {
            return occlusionRatio;
        }

        public double getHistogramDistance() {
            return histogramDistance;
        }

        public double getMeanFrameDiff() {
            return meanFrameDiff;
        }

        public double getMeanFlowMagnitude() {
            return meanFlowMagnitude;
        }

        public double getSynthesisTimeMs() {
            return synthesisTimeMs;
        }

        public boolean isSimpleLinearBlend() {
            return simpleLinearBlend;
        }

        public String getReason() {
            return reason;
        }
    }

    SynthesisOutcome synthesizeIntermediate(SynthesisRequest request);

    default void resetTemporalState() {}

    default void release() {}
}
