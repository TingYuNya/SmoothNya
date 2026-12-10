#include "sr_algorithms.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <limits>
#include <vector>

namespace smoothnya::gfx {
namespace {

constexpr float kPi = 3.14159265358979323846f;

inline float clamp01(float v) {
    if (!std::isfinite(v)) {
        return 0.0f;
    }
    return std::max(0.0f, std::min(1.0f, v));
}

inline float sanitizePositive(float v, float fallback) {
    return (std::isfinite(v) && v > 0.0f) ? v : fallback;
}

inline int clampCoord(int v, int maxExclusive) {
    return std::max(0, std::min(maxExclusive - 1, v));
}

struct Vec3 {
    float r = 0.0f;
    float g = 0.0f;
    float b = 0.0f;
};

inline Vec3 fetchRgb(const float* img, int w, int h, int x, int y) {
    const int cx = clampCoord(x, w);
    const int cy = clampCoord(y, h);
    const std::size_t idx = (static_cast<std::size_t>(cy) * static_cast<std::size_t>(w) +
                             static_cast<std::size_t>(cx)) *
                            4U;
    return {img[idx], img[idx + 1U], img[idx + 2U]};
}

inline float fastLuma2x(const Vec3& c) {
    // AMD FSR 1.0 fast 2x luma approximation: 0.5*B + (0.5*R + G).
    return 0.5f * c.b + (0.5f * c.r + c.g);
}

inline float bt709Luma(const Vec3& c) {
    return 0.2126f * c.r + 0.7152f * c.g + 0.0722f * c.b;
}

inline Vec3 sampleBilinear(const float* src, int srcW, int srcH, float sx, float sy) {
    const int x0 = static_cast<int>(std::floor(sx));
    const int y0 = static_cast<int>(std::floor(sy));
    const float fx = sx - static_cast<float>(x0);
    const float fy = sy - static_cast<float>(y0);

    const Vec3 c00 = fetchRgb(src, srcW, srcH, x0, y0);
    const Vec3 c10 = fetchRgb(src, srcW, srcH, x0 + 1, y0);
    const Vec3 c01 = fetchRgb(src, srcW, srcH, x0, y0 + 1);
    const Vec3 c11 = fetchRgb(src, srcW, srcH, x0 + 1, y0 + 1);

    const float w00 = (1.0f - fx) * (1.0f - fy);
    const float w10 = fx * (1.0f - fy);
    const float w01 = (1.0f - fx) * fy;
    const float w11 = fx * fy;

    return {
        c00.r * w00 + c10.r * w10 + c01.r * w01 + c11.r * w11,
        c00.g * w00 + c10.g * w10 + c01.g * w01 + c11.g * w11,
        c00.b * w00 + c10.b * w10 + c01.b * w01 + c11.b * w11,
    };
}

// AMD FSR 1.0 EASU gradient accumulation helper (MIT, GPUOpen-Effects/FidelityFX-FSR).
void fsrEasuSet(float& dirX, float& dirY, float& len, float weight,
                float lumaA, float lumaB, float lumaC, float lumaD, float lumaE) {
    const float dc = lumaD - lumaC;
    const float cb = lumaC - lumaB;
    const float lenXRaw = std::max(std::fabs(dc), std::fabs(cb));
    const float lenX = (lenXRaw > 1e-6f) ? clamp01(std::fabs(lumaD - lumaB) / lenXRaw) : 0.0f;
    dirX += (lumaD - lumaB) * weight;

    const float ec = lumaE - lumaC;
    const float ca = lumaC - lumaA;
    const float lenYRaw = std::max(std::fabs(ec), std::fabs(ca));
    const float lenY = (lenYRaw > 1e-6f) ? clamp01(std::fabs(lumaE - lumaA) / lenYRaw) : 0.0f;
    dirY += (lumaE - lumaA) * weight;

    len += (lenX * lenX + lenY * lenY) * weight;
}

// AMD FSR 1.0 EASU fast polynomial Lanczos2 tap accumulation (MIT).
void fsrEasuTap(Vec3& accColor, float& accWeight, float offX, float offY,
                float dirX, float dirY, float len2X, float len2Y, float lob, float clp,
                const Vec3& c) {
    const float rotX = offX * dirX + offY * dirY;
    const float rotY = offX * (-dirY) + offY * dirX;
    const float sx = rotX * len2X;
    const float sy = rotY * len2Y;
    const float d2 = std::min(sx * sx + sy * sy, clp);

    const float wB = (2.0f / 5.0f) * d2 - 1.0f;
    const float wA = lob * d2 - 1.0f;
    const float w = ((25.0f / 16.0f) * wB * wB - (25.0f / 16.0f - 1.0f)) * (wA * wA);

    accColor.r += c.r * w;
    accColor.g += c.g * w;
    accColor.b += c.b * w;
    accWeight += w;
}

void runFsr1EasuPass(const float* src, int srcW, int srcH, float* dst, int dstW, int dstH) {
    const Fsr1EasuConstants con = computeFsr1EasuConstants(
        static_cast<float>(srcW), static_cast<float>(srcH),
        static_cast<float>(srcW), static_cast<float>(srcH),
        static_cast<float>(dstW), static_cast<float>(dstH));

    for (int y = 0; y < dstH; ++y) {
        for (int x = 0; x < dstW; ++x) {
            const float ppX = static_cast<float>(x) * con.con0[0] + con.con0[2];
            const float ppY = static_cast<float>(y) * con.con0[1] + con.con0[3];
            const float fpX = std::floor(ppX);
            const float fpY = std::floor(ppY);
            const float fracX = ppX - fpX;
            const float fracY = ppY - fpY;

            const int ix = static_cast<int>(fpX);
            const int iy = static_cast<int>(fpY);

            // 12-tap cross neighborhood:
            //     b c
            //   e f g h
            //   i j k l
            //     n o
            const Vec3 b = fetchRgb(src, srcW, srcH, ix, iy - 1);
            const Vec3 c = fetchRgb(src, srcW, srcH, ix + 1, iy - 1);
            const Vec3 e = fetchRgb(src, srcW, srcH, ix - 1, iy);
            const Vec3 f = fetchRgb(src, srcW, srcH, ix, iy);
            const Vec3 g = fetchRgb(src, srcW, srcH, ix + 1, iy);
            const Vec3 h = fetchRgb(src, srcW, srcH, ix + 2, iy);
            const Vec3 i = fetchRgb(src, srcW, srcH, ix - 1, iy + 1);
            const Vec3 j = fetchRgb(src, srcW, srcH, ix, iy + 1);
            const Vec3 k = fetchRgb(src, srcW, srcH, ix + 1, iy + 1);
            const Vec3 l = fetchRgb(src, srcW, srcH, ix + 2, iy + 1);
            const Vec3 n = fetchRgb(src, srcW, srcH, ix, iy + 2);
            const Vec3 o = fetchRgb(src, srcW, srcH, ix + 1, iy + 2);

            const float bL = fastLuma2x(b);
            const float cL = fastLuma2x(c);
            const float eL = fastLuma2x(e);
            const float fL = fastLuma2x(f);
            const float gL = fastLuma2x(g);
            const float hL = fastLuma2x(h);
            const float iL = fastLuma2x(i);
            const float jL = fastLuma2x(j);
            const float kL = fastLuma2x(k);
            const float lL = fastLuma2x(l);
            const float nL = fastLuma2x(n);
            const float oL = fastLuma2x(o);

            float dirX = 0.0f;
            float dirY = 0.0f;
            float len = 0.0f;
            fsrEasuSet(dirX, dirY, len, (1.0f - fracX) * (1.0f - fracY), bL, eL, fL, gL, jL);
            fsrEasuSet(dirX, dirY, len, fracX * (1.0f - fracY), cL, fL, gL, hL, kL);
            fsrEasuSet(dirX, dirY, len, (1.0f - fracX) * fracY, fL, iL, jL, kL, nL);
            fsrEasuSet(dirX, dirY, len, fracX * fracY, gL, jL, kL, lL, oL);

            const float dirR2 = dirX * dirX + dirY * dirY;
            if (dirR2 < (1.0f / 32768.0f)) {
                dirX = 1.0f;
                dirY = 0.0f;
            } else {
                const float invDirR = 1.0f / std::sqrt(dirR2);
                dirX *= invDirR;
                dirY *= invDirR;
            }

            len = len * 0.5f;
            len *= len;

            const float maxAbsDir = std::max(std::fabs(dirX), std::fabs(dirY));
            const float stretch =
                (maxAbsDir > 1e-6f) ? ((dirX * dirX + dirY * dirY) / maxAbsDir) : 1.0f;
            const float len2X = 1.0f + (stretch - 1.0f) * len;
            const float len2Y = 1.0f - 0.5f * len;
            const float lob = 0.5f + ((0.25f - 0.04f) - 0.5f) * len;
            const float clp = 1.0f / lob;

            Vec3 accColor{0.0f, 0.0f, 0.0f};
            float accWeight = 0.0f;
            fsrEasuTap(accColor, accWeight, 0.0f - fracX, -1.0f - fracY, dirX, dirY, len2X, len2Y, lob, clp, b);
            fsrEasuTap(accColor, accWeight, 1.0f - fracX, -1.0f - fracY, dirX, dirY, len2X, len2Y, lob, clp, c);
            fsrEasuTap(accColor, accWeight, -1.0f - fracX, 0.0f - fracY, dirX, dirY, len2X, len2Y, lob, clp, e);
            fsrEasuTap(accColor, accWeight, 0.0f - fracX, 0.0f - fracY, dirX, dirY, len2X, len2Y, lob, clp, f);
            fsrEasuTap(accColor, accWeight, 1.0f - fracX, 0.0f - fracY, dirX, dirY, len2X, len2Y, lob, clp, g);
            fsrEasuTap(accColor, accWeight, 2.0f - fracX, 0.0f - fracY, dirX, dirY, len2X, len2Y, lob, clp, h);
            fsrEasuTap(accColor, accWeight, -1.0f - fracX, 1.0f - fracY, dirX, dirY, len2X, len2Y, lob, clp, i);
            fsrEasuTap(accColor, accWeight, 0.0f - fracX, 1.0f - fracY, dirX, dirY, len2X, len2Y, lob, clp, j);
            fsrEasuTap(accColor, accWeight, 1.0f - fracX, 1.0f - fracY, dirX, dirY, len2X, len2Y, lob, clp, k);
            fsrEasuTap(accColor, accWeight, 2.0f - fracX, 1.0f - fracY, dirX, dirY, len2X, len2Y, lob, clp, l);
            fsrEasuTap(accColor, accWeight, 0.0f - fracX, 2.0f - fracY, dirX, dirY, len2X, len2Y, lob, clp, n);
            fsrEasuTap(accColor, accWeight, 1.0f - fracX, 2.0f - fracY, dirX, dirY, len2X, len2Y, lob, clp, o);

            const float invW = (std::fabs(accWeight) > 1e-6f) ? (1.0f / accWeight) : 1.0f;
            const float minR = std::min(std::min(f.r, g.r), std::min(j.r, k.r));
            const float maxR = std::max(std::max(f.r, g.r), std::max(j.r, k.r));
            const float minG = std::min(std::min(f.g, g.g), std::min(j.g, k.g));
            const float maxG = std::max(std::max(f.g, g.g), std::max(j.g, k.g));
            const float minB = std::min(std::min(f.b, g.b), std::min(j.b, k.b));
            const float maxB = std::max(std::max(f.b, g.b), std::max(j.b, k.b));

            const std::size_t outIdx =
                (static_cast<std::size_t>(y) * static_cast<std::size_t>(dstW) +
                 static_cast<std::size_t>(x)) *
                4U;
            dst[outIdx] = clamp01(std::max(minR, std::min(maxR, accColor.r * invW)));
            dst[outIdx + 1U] = clamp01(std::max(minG, std::min(maxG, accColor.g * invW)));
            dst[outIdx + 2U] = clamp01(std::max(minB, std::min(maxB, accColor.b * invW)));
            dst[outIdx + 3U] = 1.0f;
        }
    }
}

void runFsr1RcasPass(const float* src, int w, int h, float* dst, float uiSharpness, bool denoise) {
    const Fsr1RcasConstants con = computeFsr1RcasConstants(uiSharpnessToRcasStops(uiSharpness));
    const float sharp = con.linearSharpness;

    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            const Vec3 b = fetchRgb(src, w, h, x, y - 1);
            const Vec3 d = fetchRgb(src, w, h, x - 1, y);
            const Vec3 e = fetchRgb(src, w, h, x, y);
            const Vec3 f = fetchRgb(src, w, h, x + 1, y);
            const Vec3 hTap = fetchRgb(src, w, h, x, y + 1);

            const float bL = fastLuma2x(b);
            const float dL = fastLuma2x(d);
            const float eL = fastLuma2x(e);
            const float fL = fastLuma2x(f);
            const float hL = fastLuma2x(hTap);

            float nz = 0.25f * (bL + dL + fL + hL) - eL;
            const float rangeL = std::max(std::max(std::max(bL, dL), std::max(fL, hL)), eL) -
                                 std::min(std::min(std::min(bL, dL), std::min(fL, hL)), eL);
            nz = clamp01(std::fabs(nz) / std::max(rangeL, 1e-5f));
            nz = -0.5f * nz + 1.0f;

            auto computeLobe = [](float cb, float cd, float ce, float cf, float ch) -> float {
                const float mn4 = std::min(std::min(cb, cd), std::min(cf, ch));
                const float mx4 = std::max(std::max(cb, cd), std::max(cf, ch));
                const float hitMin = std::min(mn4, ce) / std::max(4.0f * mx4, 1e-5f);
                const float denomMax = 4.0f * mn4 - 4.0f;
                const float hitMax =
                    (std::fabs(denomMax) > 1e-5f) ? ((1.0f - std::max(mx4, ce)) / denomMax) : 0.0f;
                return std::max(-hitMin, hitMax);
            };

            const float lobeR = computeLobe(b.r, d.r, e.r, f.r, hTap.r);
            const float lobeG = computeLobe(b.g, d.g, e.g, f.g, hTap.g);
            const float lobeB = computeLobe(b.b, d.b, e.b, f.b, hTap.b);

            float lobe =
                std::max(-kFsrRcasLimit,
                         std::min(std::max(lobeR, std::max(lobeG, lobeB)), 0.0f)) *
                sharp;
            if (denoise) {
                lobe *= nz;
            }

            const float rcpL = 1.0f / (4.0f * lobe + 1.0f);
            const std::size_t outIdx =
                (static_cast<std::size_t>(y) * static_cast<std::size_t>(w) +
                 static_cast<std::size_t>(x)) *
                4U;
            dst[outIdx] = clamp01((lobe * (b.r + d.r + hTap.r + f.r) + e.r) * rcpL);
            dst[outIdx + 1U] = clamp01((lobe * (b.g + d.g + hTap.g + f.g) + e.g) * rcpL);
            dst[outIdx + 2U] = clamp01((lobe * (b.b + d.b + hTap.b + f.b) + e.b) * rcpL);
            dst[outIdx + 3U] = 1.0f;
        }
    }
}

void runCasPass(const float* src, int srcW, int srcH, float* dst, int dstW, int dstH,
                float sharpness) {
    const CasConstants con = computeCasConstants(
        static_cast<float>(srcW), static_cast<float>(srcH),
        static_cast<float>(dstW), static_cast<float>(dstH), sharpness);

    // If scaling is requested, first resample cleanly to target dims then run exact 3x3/5-tap CAS.
    std::vector<float> scaled;
    const float* workSrc = src;
    if (srcW != dstW || srcH != dstH) {
        scaled.resize(static_cast<std::size_t>(dstW) * static_cast<std::size_t>(dstH) * 4U);
        for (int y = 0; y < dstH; ++y) {
            const float sy = static_cast<float>(y) * con.const0[1] + con.const0[3];
            for (int x = 0; x < dstW; ++x) {
                const float sx = static_cast<float>(x) * con.const0[0] + con.const0[2];
                const Vec3 c = sampleBilinear(src, srcW, srcH, sx, sy);
                const std::size_t idx =
                    (static_cast<std::size_t>(y) * static_cast<std::size_t>(dstW) +
                     static_cast<std::size_t>(x)) *
                    4U;
                scaled[idx] = c.r;
                scaled[idx + 1U] = c.g;
                scaled[idx + 2U] = c.b;
                scaled[idx + 3U] = 1.0f;
            }
        }
        workSrc = scaled.data();
    }

    for (int y = 0; y < dstH; ++y) {
        for (int x = 0; x < dstW; ++x) {
            const Vec3 a = fetchRgb(workSrc, dstW, dstH, x - 1, y - 1);
            const Vec3 b = fetchRgb(workSrc, dstW, dstH, x, y - 1);
            const Vec3 c = fetchRgb(workSrc, dstW, dstH, x + 1, y - 1);
            const Vec3 d = fetchRgb(workSrc, dstW, dstH, x - 1, y);
            const Vec3 e = fetchRgb(workSrc, dstW, dstH, x, y);
            const Vec3 f = fetchRgb(workSrc, dstW, dstH, x + 1, y);
            const Vec3 g = fetchRgb(workSrc, dstW, dstH, x - 1, y + 1);
            const Vec3 h = fetchRgb(workSrc, dstW, dstH, x, y + 1);
            const Vec3 i = fetchRgb(workSrc, dstW, dstH, x + 1, y + 1);

            // Soft min/max with better diagonals (exact AMD ffx_cas.h math, MIT).
            float mnG = std::min(std::min(std::min(d.g, e.g), std::min(f.g, b.g)), h.g);
            const float mnG2 = std::min(std::min(std::min(a.g, c.g), std::min(g.g, i.g)), mnG);
            mnG += mnG2;

            float mxG = std::max(std::max(std::max(d.g, e.g), std::max(f.g, b.g)), h.g);
            const float mxG2 = std::max(std::max(std::max(a.g, c.g), std::max(g.g, i.g)), mxG);
            mxG += mxG2;

            const float rcpMxG = (mxG > 1e-5f) ? (1.0f / mxG) : 0.0f;
            const float ampG = std::sqrt(clamp01(std::min(mnG, 2.0f - mxG) * rcpMxG));
            const float w = ampG * con.sharpnessPeak;
            const float rcpWeight = 1.0f / (1.0f + 4.0f * w);

            const std::size_t outIdx =
                (static_cast<std::size_t>(y) * static_cast<std::size_t>(dstW) +
                 static_cast<std::size_t>(x)) *
                4U;
            dst[outIdx] = clamp01((w * (b.r + d.r + f.r + h.r) + e.r) * rcpWeight);
            dst[outIdx + 1U] = clamp01((w * (b.g + d.g + f.g + h.g) + e.g) * rcpWeight);
            dst[outIdx + 2U] = clamp01((w * (b.b + d.b + f.b + h.b) + e.b) * rcpWeight);
            dst[outIdx + 3U] = 1.0f;
        }
    }
}

void runAnime4kTwoPass(const float* src, int srcW, int srcH, float* dst, int dstW, int dstH,
                       float sharpness) {
    // Pass 1: Signed feature extraction (representing RGBA16F signed intermediate required for
    // CReLU max(x, 0) / max(-x, 0)). Channel 0 = horizontal Sobel, 1 = vertical Sobel,
    // 2 = signed Laplacian edge residual, 3 = local max luma for highlight clamping.
    const std::size_t srcPixels = static_cast<std::size_t>(srcW) * static_cast<std::size_t>(srcH);
    std::vector<float> featSigned(srcPixels * 4U, 0.0f);

    for (int y = 0; y < srcH; ++y) {
        for (int x = 0; x < srcW; ++x) {
            const float tl = bt709Luma(fetchRgb(src, srcW, srcH, x - 1, y - 1));
            const float tc = bt709Luma(fetchRgb(src, srcW, srcH, x, y - 1));
            const float tr = bt709Luma(fetchRgb(src, srcW, srcH, x + 1, y - 1));
            const float ml = bt709Luma(fetchRgb(src, srcW, srcH, x - 1, y));
            const float mc = bt709Luma(fetchRgb(src, srcW, srcH, x, y));
            const float mr = bt709Luma(fetchRgb(src, srcW, srcH, x + 1, y));
            const float bl = bt709Luma(fetchRgb(src, srcW, srcH, x - 1, y + 1));
            const float bc = bt709Luma(fetchRgb(src, srcW, srcH, x, y + 1));
            const float br = bt709Luma(fetchRgb(src, srcW, srcH, x + 1, y + 1));

            const float gx = (-tl - 2.0f * ml - bl) + (tr + 2.0f * mr + br);
            const float gy = (-tl - 2.0f * tc - tr) + (bl + 2.0f * bc + br);
            const float lap = 4.0f * mc - (tc + ml + mr + bc);
            const float maxL = std::max(std::max(std::max(tc, ml), std::max(mr, bc)), mc);

            const std::size_t idx =
                (static_cast<std::size_t>(y) * static_cast<std::size_t>(srcW) +
                 static_cast<std::size_t>(x)) *
                4U;
            featSigned[idx] = gx;
            featSigned[idx + 1U] = gy;
            featSigned[idx + 2U] = lap;  // Signed! Preserves both dark-line and bright-edge polarity.
            featSigned[idx + 3U] = maxL;
        }
    }

    // Pass 2: CReLU residual edge restoration + Anime4K highlight clamp.
    const float strength = 0.15f + 0.45f * clamp01(sharpness);
    const float scaleX = static_cast<float>(srcW) / static_cast<float>(dstW);
    const float scaleY = static_cast<float>(srcH) / static_cast<float>(dstH);

    for (int y = 0; y < dstH; ++y) {
        const float sy = (static_cast<float>(y) + 0.5f) * scaleY - 0.5f;
        const int iy = clampCoord(static_cast<int>(std::round(sy)), srcH);
        for (int x = 0; x < dstW; ++x) {
            const float sx = (static_cast<float>(x) + 0.5f) * scaleX - 0.5f;
            const int ix = clampCoord(static_cast<int>(std::round(sx)), srcW);

            const Vec3 base = sampleBilinear(src, srcW, srcH, sx, sy);
            const std::size_t fIdx =
                (static_cast<std::size_t>(iy) * static_cast<std::size_t>(srcW) +
                 static_cast<std::size_t>(ix)) *
                4U;

            const float gx = featSigned[fIdx];
            const float gy = featSigned[fIdx + 1U];
            const float lap = featSigned[fIdx + 2U];
            const float localMaxL = featSigned[fIdx + 3U];

            // CReLU splits signed activation into positive & negative non-negative branches.
            const float posEdge = std::max(lap, 0.0f);
            const float negEdge = std::max(-lap, 0.0f);
            const float gradMag = clamp01(std::sqrt(gx * gx + gy * gy) * 0.5f);
            // Darken thin anime outlines slightly stronger than brightening highlights.
            const float residual = strength * gradMag * (0.45f * posEdge - 0.65f * negEdge);

            Vec3 restored{
                clamp01(base.r + residual),
                clamp01(base.g + residual),
                clamp01(base.b + residual),
            };

            // Anime4K Clamp_Highlights: prevent ringing overshoot above local max luminance.
            const float currL = bt709Luma(restored);
            const float overshoot = currL - std::min(currL, localMaxL);
            if (overshoot > 0.0f) {
                restored.r = clamp01(restored.r - overshoot);
                restored.g = clamp01(restored.g - overshoot);
                restored.b = clamp01(restored.b - overshoot);
            }

            const std::size_t outIdx =
                (static_cast<std::size_t>(y) * static_cast<std::size_t>(dstW) +
                 static_cast<std::size_t>(x)) *
                4U;
            dst[outIdx] = restored.r;
            dst[outIdx + 1U] = restored.g;
            dst[outIdx + 2U] = restored.b;
            dst[outIdx + 3U] = 1.0f;
        }
    }
}

void runSeparable4x4Pass(const float* src, int srcW, int srcH, float* dst, int dstW, int dstH,
                         float (*weightFn)(float)) {
    const float scaleX = static_cast<float>(srcW) / static_cast<float>(dstW);
    const float scaleY = static_cast<float>(srcH) / static_cast<float>(dstH);

    for (int y = 0; y < dstH; ++y) {
        const float sy = (static_cast<float>(y) + 0.5f) * scaleY - 0.5f;
        const int iy = static_cast<int>(std::floor(sy));
        const float fy = sy - static_cast<float>(iy);
        float wy[4];
        for (int ky = -1; ky <= 2; ++ky) {
            wy[ky + 1] = weightFn(static_cast<float>(ky) - fy);
        }

        for (int x = 0; x < dstW; ++x) {
            const float sx = (static_cast<float>(x) + 0.5f) * scaleX - 0.5f;
            const int ix = static_cast<int>(std::floor(sx));
            const float fx = sx - static_cast<float>(ix);
            float wx[4];
            for (int kx = -1; kx <= 2; ++kx) {
                wx[kx + 1] = weightFn(static_cast<float>(kx) - fx);
            }

            Vec3 acc{0.0f, 0.0f, 0.0f};
            float sumW = 0.0f;
            for (int ky = -1; ky <= 2; ++ky) {
                for (int kx = -1; kx <= 2; ++kx) {
                    const float w = wx[kx + 1] * wy[ky + 1];
                    const Vec3 c = fetchRgb(src, srcW, srcH, ix + kx, iy + ky);
                    acc.r += c.r * w;
                    acc.g += c.g * w;
                    acc.b += c.b * w;
                    sumW += w;
                }
            }

            const float invW = (std::fabs(sumW) > 1e-6f) ? (1.0f / sumW) : 1.0f;
            const std::size_t outIdx =
                (static_cast<std::size_t>(y) * static_cast<std::size_t>(dstW) +
                 static_cast<std::size_t>(x)) *
                4U;
            dst[outIdx] = clamp01(acc.r * invW);
            dst[outIdx + 1U] = clamp01(acc.g * invW);
            dst[outIdx + 2U] = clamp01(acc.b * invW);
            dst[outIdx + 3U] = 1.0f;
        }
    }
}

}  // namespace

SrAlgorithm sanitizeAlgorithm(int32_t rawId) {
    switch (rawId) {
        case 0:
            return SrAlgorithm::kBilinear;
        case 1:
            return SrAlgorithm::kBicubic;
        case 2:
            return SrAlgorithm::kLanczos2;
        case 3:
            return SrAlgorithm::kCas;
        case 4:
            return SrAlgorithm::kFsr1;
        case 5:
            return SrAlgorithm::kAnime4k;
        default:
            return SrAlgorithm::kFsr1;
    }
}

const char* algorithmName(SrAlgorithm algo) {
    switch (algo) {
        case SrAlgorithm::kBilinear:
            return "BILINEAR";
        case SrAlgorithm::kBicubic:
            return "BICUBIC_CATMULL_ROM";
        case SrAlgorithm::kLanczos2:
            return "LANCZOS2";
        case SrAlgorithm::kCas:
            return "FIDELITYFX_CAS";
        case SrAlgorithm::kFsr1:
            return "AMD_FSR1_EASU_RCAS";
        case SrAlgorithm::kAnime4k:
            return "ANIME4K_CRELU_2PASS";
        default:
            return "UNKNOWN";
    }
}

uint32_t floatToBits(float v) {
    uint32_t bits = 0;
    std::memcpy(&bits, &v, sizeof(bits));
    return bits;
}

uint16_t floatToHalfBits(float v) {
    const uint32_t bits = floatToBits(v);
    const uint32_t sign = (bits >> 16U) & 0x8000U;
    const uint32_t exp = (bits >> 23U) & 0xFFU;
    uint32_t mant = bits & 0x007FFFFFU;

    if (exp == 0xFFU) {
        // NaN or Inf
        const uint32_t halfMant = (mant != 0U) ? 0x0200U : 0U;
        return static_cast<uint16_t>(sign | 0x7C00U | halfMant);
    }

    int32_t halfExp = static_cast<int32_t>(exp) - 127 + 15;
    if (halfExp >= 31) {
        return static_cast<uint16_t>(sign | 0x7C00U);
    }
    if (halfExp <= 0) {
        if (halfExp < -10) {
            return static_cast<uint16_t>(sign);
        }
        mant = (mant | 0x00800000U) >> static_cast<uint32_t>(1 - halfExp);
        return static_cast<uint16_t>(sign | ((mant + 0x00001000U) >> 13U));
    }

    const uint32_t roundedMant = mant + 0x00001000U;
    if ((roundedMant & 0x00800000U) != 0U) {
        ++halfExp;
        if (halfExp >= 31) {
            return static_cast<uint16_t>(sign | 0x7C00U);
        }
        return static_cast<uint16_t>(sign | (static_cast<uint32_t>(halfExp) << 10U));
    }
    return static_cast<uint16_t>(sign | (static_cast<uint32_t>(halfExp) << 10U) |
                                 (roundedMant >> 13U));
}

uint32_t packHalf2x16(float x, float y) {
    const uint32_t lo = static_cast<uint32_t>(floatToHalfBits(x));
    const uint32_t hi = static_cast<uint32_t>(floatToHalfBits(y));
    return lo | (hi << 16U);
}

Fsr1EasuConstants computeFsr1EasuConstants(float inViewportW, float inViewportH,
                                           float inTextureW, float inTextureH,
                                           float outSizeW, float outSizeH) {
    const float vpW = sanitizePositive(inViewportW, 1.0f);
    const float vpH = sanitizePositive(inViewportH, 1.0f);
    const float texW = sanitizePositive(inTextureW, vpW);
    const float texH = sanitizePositive(inTextureH, vpH);
    const float outW = sanitizePositive(outSizeW, vpW);
    const float outH = sanitizePositive(outSizeH, vpH);

    Fsr1EasuConstants c{};
    // Output integer pixel position to input pixel position.
    c.con0[0] = vpW / outW;
    c.con0[1] = vpH / outH;
    c.con0[2] = 0.5f * vpW / outW - 0.5f;
    c.con0[3] = 0.5f * vpH / outH - 0.5f;

    // Input pixel position to normalized UV + gather4 offset (0).
    c.con1[0] = 1.0f / texW;
    c.con1[1] = 1.0f / texH;
    c.con1[2] = 1.0f / texW;
    c.con1[3] = -1.0f / texH;

    // Offsets from gather4 center (0) to centers (1) and (2).
    c.con2[0] = -1.0f / texW;
    c.con2[1] = 2.0f / texH;
    c.con2[2] = 1.0f / texW;
    c.con2[3] = 2.0f / texH;

    // Offset from gather4 center (0) to center (3).
    c.con3[0] = 0.0f;
    c.con3[1] = 4.0f / texH;
    c.con3[2] = 0.0f;
    c.con3[3] = 0.0f;
    return c;
}

Fsr1RcasConstants computeFsr1RcasConstants(float sharpnessStops) {
    float stops = std::isfinite(sharpnessStops) ? sharpnessStops : 0.2f;
    stops = std::max(kFsrRcasMinStops, std::min(kFsrRcasMaxStops, stops));
    const float linear = std::exp2(-stops);

    Fsr1RcasConstants c{};
    c.clampedStops = stops;
    c.linearSharpness = linear;
    c.rcasLimit = kFsrRcasLimit;
    c.con0Bits = floatToBits(linear);
    c.con1Half2 = packHalf2x16(linear, linear);
    return c;
}

float uiSharpnessToRcasStops(float uiSharpness) {
    const float s = clamp01(uiSharpness);
    return kFsrRcasMaxStops * (1.0f - s);
}

CasConstants computeCasConstants(float inW, float inH, float outW, float outH, float sharpness) {
    const float iw = sanitizePositive(inW, 1.0f);
    const float ih = sanitizePositive(inH, 1.0f);
    const float ow = sanitizePositive(outW, iw);
    const float oh = sanitizePositive(outH, ih);
    const float s = clamp01(sharpness);

    const float scaleX = iw / ow;
    const float scaleY = ih / oh;
    const float denom = 8.0f + (5.0f - 8.0f) * s;  // lerp(8.0, 5.0, s)
    const float peak = -1.0f / denom;

    CasConstants c{};
    c.const0[0] = scaleX;
    c.const0[1] = scaleY;
    c.const0[2] = 0.5f * scaleX - 0.5f;
    c.const0[3] = 0.5f * scaleY - 0.5f;

    c.const1[0] = peak;
    c.const1[1] = 8.0f * scaleX;
    c.const1[2] = 1.0f / iw;
    c.const1[3] = 1.0f / ih;

    c.clampedSharpness = s;
    c.sharpnessPeak = peak;
    c.areaScaleRatio = std::min(kCasAreaLimit, (ow * oh) / (iw * ih));
    c.peakHalf2 = packHalf2x16(peak, 0.0f);
    return c;
}

float catmullRomWeight(float x) {
    const float ax = std::fabs(x);
    if (ax < 1.0f) {
        return 1.5f * ax * ax * ax - 2.5f * ax * ax + 1.0f;
    }
    if (ax < 2.0f) {
        return -0.5f * ax * ax * ax + 2.5f * ax * ax - 4.0f * ax + 2.0f;
    }
    return 0.0f;
}

float lanczos2Weight(float x) {
    const float ax = std::fabs(x);
    if (ax < 1e-6f) {
        return 1.0f;
    }
    if (ax >= 2.0f) {
        return 0.0f;
    }
    const float px = kPi * ax;
    const float sinc1 = std::sin(px) / px;
    const float px2 = px * 0.5f;
    const float sinc2 = std::sin(px2) / px2;
    return sinc1 * sinc2;
}

bool runReferenceSrPass(SrAlgorithm algo, const float* srcRgba, int srcW, int srcH,
                        float* dstRgba, int dstW, int dstH, float sharpness, bool denoise) {
    if (srcRgba == nullptr || dstRgba == nullptr || srcW <= 0 || srcH <= 0 || dstW <= 0 ||
        dstH <= 0) {
        return false;
    }

    switch (algo) {
        case SrAlgorithm::kBilinear: {
            const float scaleX = static_cast<float>(srcW) / static_cast<float>(dstW);
            const float scaleY = static_cast<float>(srcH) / static_cast<float>(dstH);
            for (int y = 0; y < dstH; ++y) {
                const float sy = (static_cast<float>(y) + 0.5f) * scaleY - 0.5f;
                for (int x = 0; x < dstW; ++x) {
                    const float sx = (static_cast<float>(x) + 0.5f) * scaleX - 0.5f;
                    const Vec3 c = sampleBilinear(srcRgba, srcW, srcH, sx, sy);
                    const std::size_t idx =
                        (static_cast<std::size_t>(y) * static_cast<std::size_t>(dstW) +
                         static_cast<std::size_t>(x)) *
                        4U;
                    dstRgba[idx] = clamp01(c.r);
                    dstRgba[idx + 1U] = clamp01(c.g);
                    dstRgba[idx + 2U] = clamp01(c.b);
                    dstRgba[idx + 3U] = 1.0f;
                }
            }
            return true;
        }
        case SrAlgorithm::kBicubic:
            runSeparable4x4Pass(srcRgba, srcW, srcH, dstRgba, dstW, dstH, catmullRomWeight);
            return true;
        case SrAlgorithm::kLanczos2:
            runSeparable4x4Pass(srcRgba, srcW, srcH, dstRgba, dstW, dstH, lanczos2Weight);
            return true;
        case SrAlgorithm::kCas:
            runCasPass(srcRgba, srcW, srcH, dstRgba, dstW, dstH, sharpness);
            return true;
        case SrAlgorithm::kFsr1: {
            std::vector<float> intermediate(
                static_cast<std::size_t>(dstW) * static_cast<std::size_t>(dstH) * 4U);
            runFsr1EasuPass(srcRgba, srcW, srcH, intermediate.data(), dstW, dstH);
            runFsr1RcasPass(intermediate.data(), dstW, dstH, dstRgba, sharpness, denoise);
            return true;
        }
        case SrAlgorithm::kAnime4k:
            runAnime4kTwoPass(srcRgba, srcW, srcH, dstRgba, dstW, dstH, sharpness);
            return true;
        default:
            return false;
    }
}

ReferenceBenchmarkResult runReferenceBenchmark(SrAlgorithm algo, int srcW, int srcH,
                                               int dstW, int dstH, float sharpness) {
    ReferenceBenchmarkResult res{};
    const int sw = std::max(8, std::min(512, srcW));
    const int sh = std::max(8, std::min(512, srcH));
    const int dw = std::max(8, std::min(1024, dstW));
    const int dh = std::max(8, std::min(1024, dstH));

    // Deterministic synthetic diagonal edge + checkerboard + gradient test pattern.
    std::vector<float> src(static_cast<std::size_t>(sw) * static_cast<std::size_t>(sh) * 4U);
    for (int y = 0; y < sh; ++y) {
        for (int x = 0; x < sw; ++x) {
            const float u = static_cast<float>(x) / static_cast<float>(sw);
            const float v = static_cast<float>(y) / static_cast<float>(sh);
            const bool diag = ((x + y) % 12) < 6;
            const float r = diag ? (0.15f + 0.70f * u) : (0.85f - 0.65f * v);
            const float g = diag ? (0.20f + 0.60f * v) : (0.75f - 0.50f * u);
            const float b = 0.25f + 0.50f * ((x ^ y) & 1 ? 1.0f : 0.0f);
            const std::size_t idx =
                (static_cast<std::size_t>(y) * static_cast<std::size_t>(sw) +
                 static_cast<std::size_t>(x)) *
                4U;
            src[idx] = clamp01(r);
            src[idx + 1U] = clamp01(g);
            src[idx + 2U] = clamp01(b);
            src[idx + 3U] = 1.0f;
        }
    }

    std::vector<float> dst(static_cast<std::size_t>(dw) * static_cast<std::size_t>(dh) * 4U, 0.0f);
    std::vector<float> bilinearRef(dst.size(), 0.0f);

    const auto t0 = std::chrono::steady_clock::now();
    const bool ok = runReferenceSrPass(algo, src.data(), sw, sh, dst.data(), dw, dh, sharpness, true);
    const auto t1 = std::chrono::steady_clock::now();

    res.elapsedMs = std::chrono::duration<double, std::milli>(t1 - t0).count();
    if (!ok) {
        res.validOutput = false;
        return res;
    }

    runReferenceSrPass(SrAlgorithm::kBilinear, src.data(), sw, sh, bilinearRef.data(), dw, dh, 0.0f,
                       false);

    float minCh = std::numeric_limits<float>::max();
    float maxCh = std::numeric_limits<float>::lowest();
    double lumaSum = 0.0;
    double edgeSumDst = 0.0;
    double edgeSumRef = 0.0;
    int32_t badCount = 0;

    for (int y = 0; y < dh; ++y) {
        for (int x = 0; x < dw; ++x) {
            const std::size_t idx =
                (static_cast<std::size_t>(y) * static_cast<std::size_t>(dw) +
                 static_cast<std::size_t>(x)) *
                4U;
            for (std::size_t c = 0; c < 4U; ++c) {
                const float v = dst[idx + c];
                if (!std::isfinite(v)) {
                    ++badCount;
                } else {
                    minCh = std::min(minCh, v);
                    maxCh = std::max(maxCh, v);
                }
            }
            const float lDst = bt709Luma({dst[idx], dst[idx + 1U], dst[idx + 2U]});
            lumaSum += static_cast<double>(lDst);

            if (x > 0 && y > 0) {
                const std::size_t leftIdx = idx - 4U;
                const float lLeftDst =
                    bt709Luma({dst[leftIdx], dst[leftIdx + 1U], dst[leftIdx + 2U]});
                const float lRef =
                    bt709Luma({bilinearRef[idx], bilinearRef[idx + 1U], bilinearRef[idx + 2U]});
                const float lLeftRef = bt709Luma(
                    {bilinearRef[leftIdx], bilinearRef[leftIdx + 1U], bilinearRef[leftIdx + 2U]});
                edgeSumDst += static_cast<double>(std::fabs(lDst - lLeftDst));
                edgeSumRef += static_cast<double>(std::fabs(lRef - lLeftRef));
            }
        }
    }

    const double pixelCount = static_cast<double>(dw) * static_cast<double>(dh);
    res.nanInfCount = badCount;
    res.minChannel = minCh;
    res.maxChannel = maxCh;
    res.meanLuma = static_cast<float>(lumaSum / pixelCount);
    res.edgeContrastDelta = static_cast<float>((edgeSumDst - edgeSumRef) / pixelCount);
    res.validOutput = (badCount == 0) && (minCh >= -1e-4f) && (maxCh <= 1.0001f);
    return res;
}

}  // namespace smoothnya::gfx
