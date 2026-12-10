package com.hzlock.coloros.core.framegen;

import java.util.Arrays;

/**
 * Clean-room pure-Java 3-level Gaussian luma pyramid + coarse-to-fine SAD block-matching +
 * Lucas-Kanade sub-pixel refinement + forward-backward consistency occlusion detector +
 * 256-bin histogram scene-cut detector + 8x8 FNV-1a duplicate detector + forward-splatted
 * bidirectional motion-compensated warp.
 *
 * <p>Algorithmically mirrors {@code native-gfx/src/main/cpp/optical_flow_fg.cpp} so host JVM
 * unit tests verify genuine motion-compensated synthesis without mocking away optical flow.
 * Strictly NOT simple linear alpha-blending ({@code simpleLinearBlend == false}).
 */
public final class PyramidalOpticalFlowSynthesizer implements FrameSynthesisBackend {

    private static final int PYRAMID_LEVELS = 3;
    private static final long FNV_OFFSET_BASIS_64 = 0xcbf29ce484222325L;
    private static final long FNV_PRIME_64 = 0x100000001b3L;

    private final int blockSize;
    private final int searchRadius;
    private float emaMeanFrameDiff = -1.0f;

    public PyramidalOpticalFlowSynthesizer() {
        this(4, 4);
    }

    public PyramidalOpticalFlowSynthesizer(int blockSize, int searchRadius) {
        this.blockSize = Math.max(2, Math.min(16, blockSize));
        this.searchRadius = Math.max(1, Math.min(16, searchRadius));
    }

    @Override
    public void resetTemporalState() {
        emaMeanFrameDiff = -1.0f;
    }

    @Override
    public SynthesisOutcome synthesizeIntermediate(SynthesisRequest request) {
        long t0 = System.nanoTime();
        if (request == null
                || request.getPrevRgba() == null
                || request.getCurrRgba() == null
                || request.getWidth() < 8
                || request.getHeight() < 8) {
            return SynthesisOutcome.failure("invalid_synthesis_request", elapsedMs(t0));
        }

        int width = request.getWidth();
        int height = request.getHeight();
        int pixelCount = width * height;
        int byteCount = pixelCount * 4;
        byte[] prevRgba = request.getPrevRgba();
        byte[] currRgba = request.getCurrRgba();
        if (prevRgba.length < byteCount || currRgba.length < byteCount) {
            return SynthesisOutcome.failure("frame_buffer_too_small", elapsedMs(t0));
        }

        float alpha = Float.isFinite(request.getAlpha())
                ? Math.max(0.05f, Math.min(0.95f, request.getAlpha()))
                : 0.5f;

        // 1. Duplicate-frame detection via 8x8 FNV-1a luma signature + sampled mean luma diff
        long prevSig = computeLumaSignature8x8(prevRgba, width, height);
        long currSig = computeLumaSignature8x8(currRgba, width, height);
        float meanDiff = computeMeanLumaDiff(prevRgba, currRgba, width, height);
        if (prevSig == currSig && meanDiff <= request.getDuplicateDiffThreshold()) {
            return SynthesisOutcome.duplicateBypass(
                    Arrays.copyOf(currRgba, byteCount), meanDiff, elapsedMs(t0));
        }

        // 2. Build 3-level Gaussian luma pyramids
        LumaPyramid pyrPrev = buildPyramid(prevRgba, width, height);
        LumaPyramid pyrCurr = buildPyramid(currRgba, width, height);

        // 3. Scene-Cut Detector: 256-bin histogram Bhattacharyya & L1 distances + SAD jump
        float[] histDists = computeHistogramDistances(pyrPrev.levels[0], pyrCurr.levels[0]);
        float bhattDist = histDists[0];
        float l1Dist = histDists[1];
        float scdThr = request.getSceneCutThreshold();

        boolean histCut = (bhattDist >= scdThr) || (l1Dist >= scdThr);
        boolean sadJumpCut = (emaMeanFrameDiff > 0.01f)
                && (meanDiff > Math.max(0.28f, emaMeanFrameDiff * 4.0f))
                && (bhattDist >= scdThr * 0.55f);

        if (histCut || sadJumpCut) {
            emaMeanFrameDiff = -1.0f;
            return SynthesisOutcome.sceneCutBypass(
                    Arrays.copyOf(currRgba, byteCount),
                    Math.max(bhattDist, l1Dist),
                    meanDiff,
                    elapsedMs(t0));
        }

        emaMeanFrameDiff = (emaMeanFrameDiff < 0.0f)
                ? meanDiff
                : (0.80f * emaMeanFrameDiff + 0.20f * meanDiff);

        // 4. Bidirectional coarse-to-fine SAD + Lucas-Kanade sub-pixel optical flow
        float[] flow01 = estimateOneWayFlow(pyrPrev, pyrCurr);
        float[] flow10 = estimateOneWayFlow(pyrCurr, pyrPrev);

        // 5. Forward-Backward flow consistency occlusion detector
        boolean[] occPrev = new boolean[pixelCount];
        boolean[] occCurr = new boolean[pixelCount];
        int occludedCount = 0;
        double flowMagSum = 0.0;
        float occThreshold = request.getOcclusionThreshold();

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int idx = y * width + x;
                float f01x = flow01[idx * 2];
                float f01y = flow01[idx * 2 + 1];
                float mag01 = (float) Math.hypot(f01x, f01y);
                flowMagSum += mag01;

                float nx01 = x + f01x;
                float ny01 = y + f01y;
                boolean oob01 = nx01 < 0f || ny01 < 0f || nx01 > (width - 1) || ny01 > (height - 1);
                float[] bAt01 = sampleFlowBilinear(flow10, width, height, nx01, ny01);
                float fbErr = (float) Math.hypot(f01x + bAt01[0], f01y + bAt01[1]);
                float thr01 = Math.max(occThreshold, 0.15f * mag01 + 1.0f);
                if (oob01 || fbErr > thr01) {
                    occPrev[idx] = true;
                    occludedCount++;
                }

                float f10x = flow10[idx * 2];
                float f10y = flow10[idx * 2 + 1];
                float mag10 = (float) Math.hypot(f10x, f10y);
                float nx10 = x + f10x;
                float ny10 = y + f10y;
                boolean oob10 = nx10 < 0f || ny10 < 0f || nx10 > (width - 1) || ny10 > (height - 1);
                float[] fAt10 = sampleFlowBilinear(flow01, width, height, nx10, ny10);
                float bfErr = (float) Math.hypot(f10x + fAt10[0], f10y + fAt10[1]);
                float thr10 = Math.max(occThreshold, 0.15f * mag10 + 1.0f);
                if (oob10 || bfErr > thr10) {
                    occCurr[idx] = true;
                }
            }
        }

        double occlusionRatio = (double) occludedCount / Math.max(1, pixelCount);
        double meanFlowMag = flowMagSum / Math.max(1, pixelCount);

        // 6. Forward-splat intermediate motion fields (t -> 0 and t -> 1)
        float[] sumToPrevX = new float[pixelCount];
        float[] sumToPrevY = new float[pixelCount];
        float[] sumToCurrX = new float[pixelCount];
        float[] sumToCurrY = new float[pixelCount];
        float[] sumWeight = new float[pixelCount];

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int idx = y * width + x;
                if (!occPrev[idx]) {
                    float f01x = flow01[idx * 2];
                    float f01y = flow01[idx * 2 + 1];
                    float l0 = pyrPrev.levels[0][idx];
                    float l1 = sampleLumaBilinear(pyrCurr.levels[0], width, height, x + f01x, y + f01y);
                    float photoConf = (float) Math.exp(-Math.abs(l0 - l1) * 14.0);
                    float mag = (float) Math.hypot(f01x, f01y);
                    float fgBoost = 1.0f + Math.min(12.0f, mag * 2.5f);
                    float wSplat = photoConf * fgBoost * (1.0f - alpha);
                    splatBilinear(
                            width, height,
                            x + alpha * f01x, y + alpha * f01y,
                            -alpha * f01x, -alpha * f01y,
                            (1.0f - alpha) * f01x, (1.0f - alpha) * f01y,
                            wSplat,
                            sumToPrevX, sumToPrevY, sumToCurrX, sumToCurrY, sumWeight);
                }
                if (!occCurr[idx]) {
                    float f10x = flow10[idx * 2];
                    float f10y = flow10[idx * 2 + 1];
                    float l1 = pyrCurr.levels[0][idx];
                    float l0 = sampleLumaBilinear(pyrPrev.levels[0], width, height, x + f10x, y + f10y);
                    float photoConf = (float) Math.exp(-Math.abs(l1 - l0) * 14.0);
                    float mag = (float) Math.hypot(f10x, f10y);
                    float fgBoost = 1.0f + Math.min(12.0f, mag * 2.5f);
                    float wSplat = photoConf * fgBoost * alpha;
                    splatBilinear(
                            width, height,
                            x + (1.0f - alpha) * f10x, y + (1.0f - alpha) * f10y,
                            alpha * f10x, alpha * f10y,
                            -(1.0f - alpha) * f10x, -(1.0f - alpha) * f10y,
                            wSplat,
                            sumToPrevX, sumToPrevY, sumToCurrX, sumToCurrY, sumWeight);
                }
            }
        }

        // 7. Occlusion-weighted bidirectional warp & fusion
        byte[] outRgba = new byte[byteCount];
        float[] cPrev = new float[4];
        float[] cCurr = new float[4];

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int idx = y * width + x;
                float dx0 = 0f;
                float dy0 = 0f;
                float dx1 = 0f;
                float dy1 = 0f;

                if (sumWeight[idx] > 1e-5f) {
                    float invW = 1.0f / sumWeight[idx];
                    dx0 = sumToPrevX[idx] * invW;
                    dy0 = sumToPrevY[idx] * invW;
                    dx1 = sumToCurrX[idx] * invW;
                    dy1 = sumToCurrY[idx] * invW;
                } else {
                    // Disoccluded background hole:
                    // occCurr && !occPrev => prev moved away, curr holds revealed background.
                    // occPrev && !occCurr => curr hasn't arrived yet, prev holds visible background.
                    byte[] bgSrc;
                    if (occCurr[idx] && !occPrev[idx]) {
                        bgSrc = currRgba;
                    } else if (occPrev[idx] && !occCurr[idx]) {
                        bgSrc = prevRgba;
                    } else {
                        double mag01 = Math.hypot(flow01[idx * 2], flow01[idx * 2 + 1]);
                        double mag10 = Math.hypot(flow10[idx * 2], flow10[idx * 2 + 1]);
                        bgSrc = (mag10 < mag01) ? currRgba : prevRgba;
                    }
                    int outIdx = idx * 4;
                    outRgba[outIdx] = bgSrc[outIdx];
                    outRgba[outIdx + 1] = bgSrc[outIdx + 1];
                    outRgba[outIdx + 2] = bgSrc[outIdx + 2];
                    outRgba[outIdx + 3] = bgSrc[outIdx + 3];
                    continue;
                }

                float sx0 = x + dx0;
                float sy0 = y + dy0;
                float sx1 = x + dx1;
                float sy1 = y + dy1;

                int ix0 = clampInt(Math.round(sx0), 0, width - 1);
                int iy0 = clampInt(Math.round(sy0), 0, height - 1);
                int ix1 = clampInt(Math.round(sx1), 0, width - 1);
                int iy1 = clampInt(Math.round(sy1), 0, height - 1);

                boolean visPrev = sx0 >= 0f && sy0 >= 0f && sx0 <= (width - 1) && sy0 <= (height - 1)
                        && !occPrev[iy0 * width + ix0];
                boolean visCurr = sx1 >= 0f && sy1 >= 0f && sx1 <= (width - 1) && sy1 <= (height - 1)
                        && !occCurr[iy1 * width + ix1];

                sampleRgba8Bilinear(prevRgba, width, height, sx0, sy0, cPrev);
                sampleRgba8Bilinear(currRgba, width, height, sx1, sy1, cCurr);

                float wPrev = 1.0f - alpha;
                float wCurr = alpha;
                if (visPrev && !visCurr) {
                    wPrev = 1.0f;
                    wCurr = 0.0f;
                } else if (!visPrev && visCurr) {
                    wPrev = 0.0f;
                    wCurr = 1.0f;
                } else if (!visPrev && !visCurr) {
                    if (alpha < 0.5f) {
                        wPrev = 1.0f;
                        wCurr = 0.0f;
                    } else {
                        wPrev = 0.0f;
                        wCurr = 1.0f;
                    }
                }

                float norm = Math.max(1e-6f, wPrev + wCurr);
                int outIdx = idx * 4;
                for (int c = 0; c < 4; c++) {
                    float val = (wPrev * cPrev[c] + wCurr * cCurr[c]) / norm;
                    outRgba[outIdx + c] = (byte) clampInt(Math.round(val), 0, 255);
                }
            }
        }

        return new SynthesisOutcome(
                true,
                true,
                false,
                false,
                outRgba,
                occlusionRatio,
                bhattDist,
                meanDiff,
                meanFlowMag,
                elapsedMs(t0),
                false,
                "motion_compensated_synthesized");
    }

    public static long computeLumaSignature8x8(byte[] rgba, int width, int height) {
        if (rgba == null || width <= 0 || height <= 0 || rgba.length < width * height * 4) {
            return 0L;
        }
        long hash = FNV_OFFSET_BASIS_64;
        for (int gy = 0; gy < 8; gy++) {
            int py = clampInt(((gy * 2 + 1) * height) / 16, 0, height - 1);
            for (int gx = 0; gx < 8; gx++) {
                int px = clampInt(((gx * 2 + 1) * width) / 16, 0, width - 1);
                int idx = (py * width + px) * 4;
                int r = rgba[idx] & 0xFF;
                int g = rgba[idx + 1] & 0xFF;
                int b = rgba[idx + 2] & 0xFF;
                int luma = (77 * r + 150 * g + 29 * b) >>> 10;
                hash ^= (luma & 0x3FL);
                hash *= FNV_PRIME_64;
            }
        }
        return hash;
    }

    private static float computeMeanLumaDiff(byte[] prevRgba, byte[] currRgba, int width, int height) {
        int stepX = Math.max(1, width / 64);
        int stepY = Math.max(1, height / 64);
        double sum = 0.0;
        int count = 0;
        for (int y = 0; y < height; y += stepY) {
            for (int x = 0; x < width; x += stepX) {
                int idx = (y * width + x) * 4;
                float l0 = rgbaToLuma01(prevRgba[idx] & 0xFF, prevRgba[idx + 1] & 0xFF, prevRgba[idx + 2] & 0xFF);
                float l1 = rgbaToLuma01(currRgba[idx] & 0xFF, currRgba[idx + 1] & 0xFF, currRgba[idx + 2] & 0xFF);
                sum += Math.abs(l0 - l1);
                count++;
            }
        }
        return count > 0 ? (float) (sum / count) : 0f;
    }

    private static float[] computeHistogramDistances(float[] lumaPrev, float[] lumaCurr) {
        int n = lumaPrev.length;
        int[] h0 = new int[256];
        int[] h1 = new int[256];
        for (int i = 0; i < n; i++) {
            int b0 = clampInt(Math.round(lumaPrev[i] * 255.0f), 0, 255);
            int b1 = clampInt(Math.round(lumaCurr[i] * 255.0f), 0, 255);
            h0[b0]++;
            h1[b1]++;
        }
        double invN = 1.0 / Math.max(1, n);
        double bc = 0.0;
        double l1 = 0.0;
        for (int b = 0; b < 256; b++) {
            double p = h0[b] * invN;
            double q = h1[b] * invN;
            bc += Math.sqrt(p * q);
            l1 += Math.abs(p - q);
        }
        float bhatt = (float) Math.sqrt(Math.max(0.0, 1.0 - Math.min(1.0, bc)));
        float l1Norm = (float) Math.min(1.0, 0.5 * l1);
        return new float[]{bhatt, l1Norm};
    }

    private static final class LumaPyramid {
        final int[] widths = new int[PYRAMID_LEVELS];
        final int[] heights = new int[PYRAMID_LEVELS];
        final float[][] levels = new float[PYRAMID_LEVELS][];
    }

    private static LumaPyramid buildPyramid(byte[] rgba, int w, int h) {
        LumaPyramid pyr = new LumaPyramid();
        pyr.widths[0] = w;
        pyr.heights[0] = h;
        int n0 = w * h;
        float[] lvl0 = new float[n0];
        for (int i = 0; i < n0; i++) {
            int o = i * 4;
            lvl0[i] = rgbaToLuma01(rgba[o] & 0xFF, rgba[o + 1] & 0xFF, rgba[o + 2] & 0xFF);
        }
        pyr.levels[0] = lvl0;
        for (int lvl = 1; lvl < PYRAMID_LEVELS; lvl++) {
            int pw = pyr.widths[lvl - 1];
            int ph = pyr.heights[lvl - 1];
            int dw = Math.max(1, (pw + 1) / 2);
            int dh = Math.max(1, (ph + 1) / 2);
            pyr.widths[lvl] = dw;
            pyr.heights[lvl] = dh;
            pyr.levels[lvl] = downsampleGaussian2x(pyr.levels[lvl - 1], pw, ph, dw, dh);
        }
        return pyr;
    }

    private static float[] downsampleGaussian2x(float[] src, int srcW, int srcH, int dstW, int dstH) {
        float[] kW = {1f / 16f, 4f / 16f, 6f / 16f, 4f / 16f, 1f / 16f};
        float[] tmp = new float[dstW * srcH];
        for (int y = 0; y < srcH; y++) {
            int rowBase = y * srcW;
            int outBase = y * dstW;
            for (int dx = 0; dx < dstW; dx++) {
                int cx = dx * 2;
                float acc = 0f;
                for (int k = -2; k <= 2; k++) {
                    acc += src[rowBase + clampInt(cx + k, 0, srcW - 1)] * kW[k + 2];
                }
                tmp[outBase + dx] = acc;
            }
        }
        float[] dst = new float[dstW * dstH];
        for (int dy = 0; dy < dstH; dy++) {
            int cy = dy * 2;
            int outBase = dy * dstW;
            for (int dx = 0; dx < dstW; dx++) {
                float acc = 0f;
                for (int k = -2; k <= 2; k++) {
                    acc += tmp[clampInt(cy + k, 0, srcH - 1) * dstW + dx] * kW[k + 2];
                }
                dst[outBase + dx] = acc;
            }
        }
        return dst;
    }

    private float[] estimateOneWayFlow(LumaPyramid srcPyr, LumaPyramid dstPyr) {
        float[] prevDense = null;
        int prevW = 0;
        int prevH = 0;

        for (int lvl = PYRAMID_LEVELS - 1; lvl >= 0; lvl--) {
            int w = srcPyr.widths[lvl];
            int h = srcPyr.heights[lvl];
            float[] src = srcPyr.levels[lvl];
            float[] dst = dstPyr.levels[lvl];

            int blk = (lvl == 0) ? blockSize : Math.max(2, blockSize / 2);
            int gw = Math.max(1, (w + blk - 1) / blk);
            int gh = Math.max(1, (h + blk - 1) / blk);
            int radius = (lvl == PYRAMID_LEVELS - 1) ? searchRadius : Math.max(2, searchRadius / 2);

            float[] grid = new float[gw * gh * 2];
            float[] blockLuma = new float[gw * gh];

            for (int by = 0; by < gh; by++) {
                int y0 = by * blk;
                int y1 = Math.min(h, y0 + blk);
                float cy = 0.5f * (y0 + y1 - 1);

                for (int bx = 0; bx < gw; bx++) {
                    int x0 = bx * blk;
                    int x1 = Math.min(w, x0 + blk);
                    float cx = 0.5f * (x0 + x1 - 1);

                    float sumLuma = 0f;
                    int blkPx = 0;
                    for (int yy = y0; yy < y1; yy++) {
                        int row = yy * w;
                        for (int xx = x0; xx < x1; xx++) {
                            sumLuma += src[row + xx];
                            blkPx++;
                        }
                    }
                    blockLuma[by * gw + bx] = blkPx > 0 ? (sumLuma / blkPx) : 0f;

                    int predDx = 0;
                    int predDy = 0;
                    if (prevDense != null && prevW > 0 && prevH > 0) {
                        float[] coarse = sampleFlowBilinear(prevDense, prevW, prevH, cx * 0.5f, cy * 0.5f);
                        predDx = Math.round(coarse[0] * 2.0f);
                        predDy = Math.round(coarse[1] * 2.0f);
                    }

                    float bestSad = computeBlockSad(src, dst, w, h, x0, y0, x1, y1, 0, 0);
                    int bestDx = 0;
                    int bestDy = 0;
                    float motionPenaltyUnit = 1e-4f * ((x1 - x0) * (y1 - y0));

                    for (int sy = -radius; sy <= radius; sy++) {
                        int candDy = predDy + sy;
                        for (int sx = -radius; sx <= radius; sx++) {
                            int candDx = predDx + sx;
                            if (candDx == 0 && candDy == 0) {
                                continue;
                            }
                            float distReg = motionPenaltyUnit * (Math.abs(candDx) + Math.abs(candDy));
                            float sad = computeBlockSad(src, dst, w, h, x0, y0, x1, y1, candDx, candDy)
                                    + distReg;
                            if (sad < bestSad) {
                                bestSad = sad;
                                bestDx = candDx;
                                bestDy = candDy;
                            }
                        }
                    }

                    float[] refined = refineBlockLucasKanade(
                            src, dst, w, h, x0, y0, x1, y1, bestDx, bestDy);
                    int gIdx = (by * gw + bx) * 2;
                    grid[gIdx] = refined[0];
                    grid[gIdx + 1] = refined[1];
                }
            }

            edgeAwareFilter3x3(grid, blockLuma, gw, gh);
            prevDense = upsampleBlockFlowJointBilateral(grid, blockLuma, gw, gh, blk, src, w, h);
            prevW = w;
            prevH = h;
        }
        return prevDense;
    }

    private static float computeBlockSad(
            float[] src, float[] dst, int w, int h,
            int x0, int y0, int x1, int y1, int dx, int dy) {
        float sad = 0f;
        for (int y = y0; y < y1; y++) {
            int ty = clampInt(y + dy, 0, h - 1);
            int sRow = y * w;
            int dRow = ty * w;
            for (int x = x0; x < x1; x++) {
                int tx = clampInt(x + dx, 0, w - 1);
                sad += Math.abs(src[sRow + x] - dst[dRow + tx]);
            }
        }
        return sad;
    }

    private static float[] refineBlockLucasKanade(
            float[] src, float[] dst, int w, int h,
            int x0, int y0, int x1, int y1, float initX, float initY) {
        float fx = initX;
        float fy = initY;
        for (int iter = 0; iter < 2; iter++) {
            double sumIx2 = 0.0;
            double sumIy2 = 0.0;
            double sumIxIy = 0.0;
            double sumIxIt = 0.0;
            double sumIyIt = 0.0;

            for (int y = y0; y < y1; y++) {
                for (int x = x0; x < x1; x++) {
                    float wx = x + fx;
                    float wy = y + fy;
                    if (wx < 1f || wy < 1f || wx > (w - 2) || wy > (h - 2)) {
                        continue;
                    }
                    float i0 = src[y * w + x];
                    float i1 = sampleLumaBilinear(dst, w, h, wx, wy);
                    float ix = 0.5f * (sampleLumaBilinear(dst, w, h, wx + 1f, wy)
                            - sampleLumaBilinear(dst, w, h, wx - 1f, wy));
                    float iy = 0.5f * (sampleLumaBilinear(dst, w, h, wx, wy + 1f)
                            - sampleLumaBilinear(dst, w, h, wx, wy - 1f));
                    float it = i1 - i0;
                    sumIx2 += ix * ix;
                    sumIy2 += iy * iy;
                    sumIxIy += ix * iy;
                    sumIxIt += ix * it;
                    sumIyIt += iy * it;
                }
            }

            double a11 = sumIx2 + 1e-4;
            double a22 = sumIy2 + 1e-4;
            double det = a11 * a22 - sumIxIy * sumIxIy;
            if (det <= 1e-5) {
                break;
            }
            float du = clampFloat((float) ((-a22 * sumIxIt + sumIxIy * sumIyIt) / det), -0.75f, 0.75f);
            float dv = clampFloat((float) ((sumIxIy * sumIxIt - a11 * sumIyIt) / det), -0.75f, 0.75f);
            fx += du;
            fy += dv;
            if (Math.abs(du) < 0.02f && Math.abs(dv) < 0.02f) {
                break;
            }
        }
        return new float[]{fx, fy};
    }

    private static void edgeAwareFilter3x3(float[] grid, float[] blockLuma, int gw, int gh) {
        if (gw < 2 || gh < 2) {
            return;
        }
        float[] copy = Arrays.copyOf(grid, grid.length);
        for (int y = 0; y < gh; y++) {
            for (int x = 0; x < gw; x++) {
                int cIdx = y * gw + x;
                float centerLuma = blockLuma[cIdx];
                float sumX = 0f;
                float sumY = 0f;
                float sumW = 0f;
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = clampInt(y + dy, 0, gh - 1);
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = clampInt(x + dx, 0, gw - 1);
                        int nIdx = ny * gw + nx;
                        float wColor = (float) Math.exp(-Math.abs(blockLuma[nIdx] - centerLuma) * 16.0);
                        float wSpatial = (dx == 0 && dy == 0) ? 2.0f : 1.0f;
                        float w = wColor * wSpatial;
                        sumX += copy[nIdx * 2] * w;
                        sumY += copy[nIdx * 2 + 1] * w;
                        sumW += w;
                    }
                }
                if (sumW > 1e-6f) {
                    grid[cIdx * 2] = sumX / sumW;
                    grid[cIdx * 2 + 1] = sumY / sumW;
                }
            }
        }
    }

    private static float[] upsampleBlockFlowJointBilateral(
            float[] grid, float[] blockLuma, int gw, int gh, int blk,
            float[] pixelLuma, int w, int h) {
        float[] dense = new float[w * h * 2];
        float invBlk = 1.0f / Math.max(1, blk);
        int[] gxs = new int[2];
        int[] gys = new int[2];
        float[] wxs = new float[2];
        float[] wys = new float[2];

        for (int y = 0; y < h; y++) {
            float gy = (y + 0.5f) * invBlk - 0.5f;
            int gy0 = clampInt((int) Math.floor(gy), 0, gh - 1);
            int gy1 = Math.min(gy0 + 1, gh - 1);
            float fy = clampFloat(gy - gy0, 0f, 1f);
            gys[0] = gy0;
            gys[1] = gy1;
            wys[0] = 1f - fy;
            wys[1] = fy;

            for (int x = 0; x < w; x++) {
                float gx = (x + 0.5f) * invBlk - 0.5f;
                int gx0 = clampInt((int) Math.floor(gx), 0, gw - 1);
                int gx1 = Math.min(gx0 + 1, gw - 1);
                float fx = clampFloat(gx - gx0, 0f, 1f);
                gxs[0] = gx0;
                gxs[1] = gx1;
                wxs[0] = 1f - fx;
                wxs[1] = fx;

                int pIdx = y * w + x;
                float pLuma = pixelLuma[pIdx];
                float sumX = 0f;
                float sumY = 0f;
                float sumW = 0f;
                for (int iy = 0; iy < 2; iy++) {
                    for (int ix = 0; ix < 2; ix++) {
                        int bIdx = gys[iy] * gw + gxs[ix];
                        float wSpatial = wxs[ix] * wys[iy];
                        float wRange = (float) Math.exp(-Math.abs(pLuma - blockLuma[bIdx]) * 20.0);
                        float bw = wSpatial * wRange + 1e-6f * wSpatial;
                        sumX += grid[bIdx * 2] * bw;
                        sumY += grid[bIdx * 2 + 1] * bw;
                        sumW += bw;
                    }
                }
                if (sumW > 1e-6f) {
                    dense[pIdx * 2] = sumX / sumW;
                    dense[pIdx * 2 + 1] = sumY / sumW;
                }
            }
        }
        return dense;
    }

    private static void splatBilinear(
            int w, int h, float qx, float qy,
            float dxToPrev, float dyToPrev,
            float dxToCurr, float dyToCurr,
            float weight,
            float[] sumToPrevX, float[] sumToPrevY,
            float[] sumToCurrX, float[] sumToCurrY,
            float[] sumWeight) {
        if (weight <= 0f) {
            return;
        }
        int x0 = (int) Math.floor(qx);
        int y0 = (int) Math.floor(qy);
        float fx = qx - x0;
        float fy = qy - y0;
        int[] xs = {x0, x0 + 1};
        int[] ys = {y0, y0 + 1};
        float[] wx = {1f - fx, fx};
        float[] wy = {1f - fy, fy};
        for (int iy = 0; iy < 2; iy++) {
            if (ys[iy] < 0 || ys[iy] >= h) {
                continue;
            }
            int row = ys[iy] * w;
            for (int ix = 0; ix < 2; ix++) {
                if (xs[ix] < 0 || xs[ix] >= w) {
                    continue;
                }
                float bw = weight * wx[ix] * wy[iy];
                if (bw <= 1e-7f) {
                    continue;
                }
                int idx = row + xs[ix];
                sumToPrevX[idx] += dxToPrev * bw;
                sumToPrevY[idx] += dyToPrev * bw;
                sumToCurrX[idx] += dxToCurr * bw;
                sumToCurrY[idx] += dyToCurr * bw;
                sumWeight[idx] += bw;
            }
        }
    }

    private static float sampleLumaBilinear(float[] img, int w, int h, float x, float y) {
        float cx = clampFloat(x, 0f, w - 1);
        float cy = clampFloat(y, 0f, h - 1);
        int x0 = (int) Math.floor(cx);
        int y0 = (int) Math.floor(cy);
        int x1 = Math.min(x0 + 1, w - 1);
        int y1 = Math.min(y0 + 1, h - 1);
        float fx = cx - x0;
        float fy = cy - y0;
        float v00 = img[y0 * w + x0];
        float v10 = img[y0 * w + x1];
        float v01 = img[y1 * w + x0];
        float v11 = img[y1 * w + x1];
        return (v00 + (v10 - v00) * fx) * (1f - fy) + (v01 + (v11 - v01) * fx) * fy;
    }

    private static float[] sampleFlowBilinear(float[] flow, int w, int h, float x, float y) {
        float cx = clampFloat(x, 0f, w - 1);
        float cy = clampFloat(y, 0f, h - 1);
        int x0 = (int) Math.floor(cx);
        int y0 = (int) Math.floor(cy);
        int x1 = Math.min(x0 + 1, w - 1);
        int y1 = Math.min(y0 + 1, h - 1);
        float fx = cx - x0;
        float fy = cy - y0;
        int i00 = (y0 * w + x0) * 2;
        int i10 = (y0 * w + x1) * 2;
        int i01 = (y1 * w + x0) * 2;
        int i11 = (y1 * w + x1) * 2;
        float topX = flow[i00] + (flow[i10] - flow[i00]) * fx;
        float botX = flow[i01] + (flow[i11] - flow[i01]) * fx;
        float topY = flow[i00 + 1] + (flow[i10 + 1] - flow[i00 + 1]) * fx;
        float botY = flow[i01 + 1] + (flow[i11 + 1] - flow[i01 + 1]) * fx;
        return new float[]{topX + (botX - topX) * fy, topY + (botY - topY) * fy};
    }

    private static void sampleRgba8Bilinear(
            byte[] rgba, int w, int h, float x, float y, float[] out) {
        float cx = clampFloat(x, 0f, w - 1);
        float cy = clampFloat(y, 0f, h - 1);
        int x0 = (int) Math.floor(cx);
        int y0 = (int) Math.floor(cy);
        int x1 = Math.min(x0 + 1, w - 1);
        int y1 = Math.min(y0 + 1, h - 1);
        float fx = cx - x0;
        float fy = cy - y0;
        int i00 = (y0 * w + x0) * 4;
        int i10 = (y0 * w + x1) * 4;
        int i01 = (y1 * w + x0) * 4;
        int i11 = (y1 * w + x1) * 4;
        for (int c = 0; c < 4; c++) {
            float v00 = rgba[i00 + c] & 0xFF;
            float v10 = rgba[i10 + c] & 0xFF;
            float v01 = rgba[i01 + c] & 0xFF;
            float v11 = rgba[i11 + c] & 0xFF;
            float top = v00 + (v10 - v00) * fx;
            float bot = v01 + (v11 - v01) * fx;
            out[c] = top + (bot - top) * fy;
        }
    }

    private static float rgbaToLuma01(int r, int g, int b) {
        return (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255.0f;
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static float clampFloat(float v, float lo, float hi) {
        if (!Float.isFinite(v)) {
            return lo;
        }
        return Math.max(lo, Math.min(hi, v));
    }

    private static double elapsedMs(long startNs) {
        return Math.max(0.0, (System.nanoTime() - startNs) / 1_000_000.0);
    }
}
