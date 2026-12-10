#include "optical_flow_fg.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstring>
#include <limits>

namespace smoothnya::gfx {

namespace {

constexpr int32_t kMinFrameDim = 8;
constexpr int32_t kMaxFrameDim = 4096;
constexpr uint64_t kFnvOffsetBasis64 = 14695981039346656037ull;
constexpr uint64_t kFnvPrime64 = 1099511628211ull;

inline int32_t clampInt(int32_t v, int32_t lo, int32_t hi) {
    return std::max(lo, std::min(hi, v));
}

inline float clampFloat(float v, float lo, float hi) {
    if (!std::isfinite(v)) {
        return lo;
    }
    return std::max(lo, std::min(hi, v));
}

inline float rgbaToLuma01(uint8_t r, uint8_t g, uint8_t b) {
    return (0.2126f * static_cast<float>(r) +
            0.7152f * static_cast<float>(g) +
            0.0722f * static_cast<float>(b)) *
           (1.0f / 255.0f);
}

inline float sampleLumaBilinear(const std::vector<float>& img, int32_t w, int32_t h,
                                float x, float y) {
    const float cx = clampFloat(x, 0.0f, static_cast<float>(w - 1));
    const float cy = clampFloat(y, 0.0f, static_cast<float>(h - 1));
    const int32_t x0 = static_cast<int32_t>(std::floor(cx));
    const int32_t y0 = static_cast<int32_t>(std::floor(cy));
    const int32_t x1 = std::min(x0 + 1, w - 1);
    const int32_t y1 = std::min(y0 + 1, h - 1);
    const float fx = cx - static_cast<float>(x0);
    const float fy = cy - static_cast<float>(y0);

    const float v00 = img[static_cast<size_t>(y0) * static_cast<size_t>(w) + static_cast<size_t>(x0)];
    const float v10 = img[static_cast<size_t>(y0) * static_cast<size_t>(w) + static_cast<size_t>(x1)];
    const float v01 = img[static_cast<size_t>(y1) * static_cast<size_t>(w) + static_cast<size_t>(x0)];
    const float v11 = img[static_cast<size_t>(y1) * static_cast<size_t>(w) + static_cast<size_t>(x1)];

    const float top = v00 + (v10 - v00) * fx;
    const float bot = v01 + (v11 - v01) * fx;
    return top + (bot - top) * fy;
}

inline FlowVec2 sampleFlowBilinear(const std::vector<FlowVec2>& flow, int32_t w, int32_t h,
                                   float x, float y) {
    const float cx = clampFloat(x, 0.0f, static_cast<float>(w - 1));
    const float cy = clampFloat(y, 0.0f, static_cast<float>(h - 1));
    const int32_t x0 = static_cast<int32_t>(std::floor(cx));
    const int32_t y0 = static_cast<int32_t>(std::floor(cy));
    const int32_t x1 = std::min(x0 + 1, w - 1);
    const int32_t y1 = std::min(y0 + 1, h - 1);
    const float fx = cx - static_cast<float>(x0);
    const float fy = cy - static_cast<float>(y0);

    const FlowVec2 f00 = flow[static_cast<size_t>(y0) * static_cast<size_t>(w) + static_cast<size_t>(x0)];
    const FlowVec2 f10 = flow[static_cast<size_t>(y0) * static_cast<size_t>(w) + static_cast<size_t>(x1)];
    const FlowVec2 f01 = flow[static_cast<size_t>(y1) * static_cast<size_t>(w) + static_cast<size_t>(x0)];
    const FlowVec2 f11 = flow[static_cast<size_t>(y1) * static_cast<size_t>(w) + static_cast<size_t>(x1)];

    const float topX = f00.x + (f10.x - f00.x) * fx;
    const float botX = f01.x + (f11.x - f01.x) * fx;
    const float topY = f00.y + (f10.y - f00.y) * fx;
    const float botY = f01.y + (f11.y - f01.y) * fx;
    return {topX + (botX - topX) * fy, topY + (botY - topY) * fy};
}

inline void sampleRgba8Bilinear(const uint8_t* rgba, int32_t w, int32_t h,
                                float x, float y, float outColor[4]) {
    const float cx = clampFloat(x, 0.0f, static_cast<float>(w - 1));
    const float cy = clampFloat(y, 0.0f, static_cast<float>(h - 1));
    const int32_t x0 = static_cast<int32_t>(std::floor(cx));
    const int32_t y0 = static_cast<int32_t>(std::floor(cy));
    const int32_t x1 = std::min(x0 + 1, w - 1);
    const int32_t y1 = std::min(y0 + 1, h - 1);
    const float fx = cx - static_cast<float>(x0);
    const float fy = cy - static_cast<float>(y0);

    const size_t i00 = (static_cast<size_t>(y0) * static_cast<size_t>(w) + static_cast<size_t>(x0)) * 4u;
    const size_t i10 = (static_cast<size_t>(y0) * static_cast<size_t>(w) + static_cast<size_t>(x1)) * 4u;
    const size_t i01 = (static_cast<size_t>(y1) * static_cast<size_t>(w) + static_cast<size_t>(x0)) * 4u;
    const size_t i11 = (static_cast<size_t>(y1) * static_cast<size_t>(w) + static_cast<size_t>(x1)) * 4u;

    for (int c = 0; c < 4; ++c) {
        const float top = static_cast<float>(rgba[i00 + c]) +
                          (static_cast<float>(rgba[i10 + c]) - static_cast<float>(rgba[i00 + c])) * fx;
        const float bot = static_cast<float>(rgba[i01 + c]) +
                          (static_cast<float>(rgba[i11 + c]) - static_cast<float>(rgba[i01 + c])) * fx;
        outColor[c] = top + (bot - top) * fy;
    }
}

void downsampleGaussian2x(const std::vector<float>& src, int32_t srcW, int32_t srcH,
                          std::vector<float>& dst, int32_t& dstW, int32_t& dstH) {
    dstW = std::max(1, (srcW + 1) / 2);
    dstH = std::max(1, (srcH + 1) / 2);

    // 5-tap separable Gaussian [1, 4, 6, 4, 1] / 16
    constexpr float kW[5] = {1.0f / 16.0f, 4.0f / 16.0f, 6.0f / 16.0f, 4.0f / 16.0f, 1.0f / 16.0f};
    std::vector<float> tmp(static_cast<size_t>(dstW) * static_cast<size_t>(srcH), 0.0f);

    for (int32_t y = 0; y < srcH; ++y) {
        const float* row = &src[static_cast<size_t>(y) * static_cast<size_t>(srcW)];
        float* outRow = &tmp[static_cast<size_t>(y) * static_cast<size_t>(dstW)];
        for (int32_t dx = 0; dx < dstW; ++dx) {
            const int32_t cx = dx * 2;
            float acc = 0.0f;
            for (int32_t k = -2; k <= 2; ++k) {
                const int32_t sx = clampInt(cx + k, 0, srcW - 1);
                acc += row[sx] * kW[k + 2];
            }
            outRow[dx] = acc;
        }
    }

    dst.assign(static_cast<size_t>(dstW) * static_cast<size_t>(dstH), 0.0f);
    for (int32_t dy = 0; dy < dstH; ++dy) {
        const int32_t cy = dy * 2;
        float* outRow = &dst[static_cast<size_t>(dy) * static_cast<size_t>(dstW)];
        for (int32_t dx = 0; dx < dstW; ++dx) {
            float acc = 0.0f;
            for (int32_t k = -2; k <= 2; ++k) {
                const int32_t sy = clampInt(cy + k, 0, srcH - 1);
                acc += tmp[static_cast<size_t>(sy) * static_cast<size_t>(dstW) + static_cast<size_t>(dx)] *
                       kW[k + 2];
            }
            outRow[dx] = acc;
        }
    }
}

float computeBlockSad(const std::vector<float>& src, const std::vector<float>& dst,
                      int32_t w, int32_t h,
                      int32_t bx0, int32_t by0, int32_t bx1, int32_t by1,
                      int32_t dx, int32_t dy) {
    float sad = 0.0f;
    for (int32_t y = by0; y < by1; ++y) {
        const int32_t ty = clampInt(y + dy, 0, h - 1);
        const float* sRow = &src[static_cast<size_t>(y) * static_cast<size_t>(w)];
        const float* dRow = &dst[static_cast<size_t>(ty) * static_cast<size_t>(w)];
        for (int32_t x = bx0; x < bx1; ++x) {
            const int32_t tx = clampInt(x + dx, 0, w - 1);
            sad += std::fabs(sRow[x] - dRow[tx]);
        }
    }
    return sad;
}

// Lucas-Kanade 2x2 structure tensor sub-pixel refinement over a block patch.
FlowVec2 refineBlockLucasKanade(const std::vector<float>& src, const std::vector<float>& dst,
                                int32_t w, int32_t h,
                                int32_t bx0, int32_t by0, int32_t bx1, int32_t by1,
                                FlowVec2 initFlow) {
    FlowVec2 flow = initFlow;
    constexpr int32_t kIterations = 2;
    constexpr float kReg = 1e-4f;
    constexpr float kMinDet = 1e-5f;

    for (int32_t iter = 0; iter < kIterations; ++iter) {
        double sumIx2 = 0.0;
        double sumIy2 = 0.0;
        double sumIxIy = 0.0;
        double sumIxIt = 0.0;
        double sumIyIt = 0.0;

        for (int32_t y = by0; y < by1; ++y) {
            for (int32_t x = bx0; x < bx1; ++x) {
                const float wx = static_cast<float>(x) + flow.x;
                const float wy = static_cast<float>(y) + flow.y;
                if (wx < 1.0f || wy < 1.0f ||
                    wx > static_cast<float>(w - 2) || wy > static_cast<float>(h - 2)) {
                    continue;
                }
                const float i0 = src[static_cast<size_t>(y) * static_cast<size_t>(w) +
                                     static_cast<size_t>(x)];
                const float i1 = sampleLumaBilinear(dst, w, h, wx, wy);
                const float ix = 0.5f * (sampleLumaBilinear(dst, w, h, wx + 1.0f, wy) -
                                         sampleLumaBilinear(dst, w, h, wx - 1.0f, wy));
                const float iy = 0.5f * (sampleLumaBilinear(dst, w, h, wx, wy + 1.0f) -
                                         sampleLumaBilinear(dst, w, h, wx, wy - 1.0f));
                const float it = i1 - i0;

                sumIx2 += static_cast<double>(ix * ix);
                sumIy2 += static_cast<double>(iy * iy);
                sumIxIy += static_cast<double>(ix * iy);
                sumIxIt += static_cast<double>(ix * it);
                sumIyIt += static_cast<double>(iy * it);
            }
        }

        const double a11 = sumIx2 + kReg;
        const double a22 = sumIy2 + kReg;
        const double det = a11 * a22 - sumIxIy * sumIxIy;
        if (det <= kMinDet) {
            break;
        }
        const float du = clampFloat(
            static_cast<float>((-a22 * sumIxIt + sumIxIy * sumIyIt) / det), -0.75f, 0.75f);
        const float dv = clampFloat(
            static_cast<float>((sumIxIy * sumIxIt - a11 * sumIyIt) / det), -0.75f, 0.75f);
        flow.x += du;
        flow.y += dv;
        if (std::fabs(du) < 0.02f && std::fabs(dv) < 0.02f) {
            break;
        }
    }
    return flow;
}

void edgeAwareFilter3x3Flow(std::vector<FlowVec2>& grid,
                            const std::vector<float>& blockLuma,
                            int32_t gw, int32_t gh) {
    if (gw < 2 || gh < 2) {
        return;
    }
    std::vector<FlowVec2> filtered = grid;
    for (int32_t y = 0; y < gh; ++y) {
        for (int32_t x = 0; x < gw; ++x) {
            const size_t cIdx = static_cast<size_t>(y) * static_cast<size_t>(gw) +
                                static_cast<size_t>(x);
            const float centerLuma = blockLuma[cIdx];
            float sumX = 0.0f;
            float sumY = 0.0f;
            float sumW = 0.0f;
            for (int32_t dy = -1; dy <= 1; ++dy) {
                const int32_t ny = clampInt(y + dy, 0, gh - 1);
                for (int32_t dx = -1; dx <= 1; ++dx) {
                    const int32_t nx = clampInt(x + dx, 0, gw - 1);
                    const size_t nIdx = static_cast<size_t>(ny) * static_cast<size_t>(gw) +
                                        static_cast<size_t>(nx);
                    const float lumaDiff = std::fabs(blockLuma[nIdx] - centerLuma);
                    const float wColor = std::exp(-lumaDiff * 16.0f);
                    const float wSpatial = (dx == 0 && dy == 0) ? 2.0f : 1.0f;
                    const float w = wColor * wSpatial;
                    sumX += grid[nIdx].x * w;
                    sumY += grid[nIdx].y * w;
                    sumW += w;
                }
            }
            if (sumW > 1e-6f) {
                filtered[cIdx] = {sumX / sumW, sumY / sumW};
            }
        }
    }
    grid.swap(filtered);
}

void upsampleBlockFlowJointBilateral(const std::vector<FlowVec2>& grid,
                                     const std::vector<float>& blockLuma,
                                     int32_t gw, int32_t gh, int32_t blockSize,
                                     const std::vector<float>& pixelLuma,
                                     int32_t w, int32_t h,
                                     std::vector<FlowVec2>& dense) {
    dense.resize(static_cast<size_t>(w) * static_cast<size_t>(h));
    const float invBlock = 1.0f / static_cast<float>(std::max(1, blockSize));
    for (int32_t y = 0; y < h; ++y) {
        const float gy = (static_cast<float>(y) + 0.5f) * invBlock - 0.5f;
        const int32_t gy0 = clampInt(static_cast<int32_t>(std::floor(gy)), 0, gh - 1);
        const int32_t gy1 = std::min(gy0 + 1, gh - 1);
        const float fy = clampFloat(gy - static_cast<float>(gy0), 0.0f, 1.0f);
        const int32_t gys[2] = {gy0, gy1};
        const float wys[2] = {1.0f - fy, fy};

        for (int32_t x = 0; x < w; ++x) {
            const float gx = (static_cast<float>(x) + 0.5f) * invBlock - 0.5f;
            const int32_t gx0 = clampInt(static_cast<int32_t>(std::floor(gx)), 0, gw - 1);
            const int32_t gx1 = std::min(gx0 + 1, gw - 1);
            const float fx = clampFloat(gx - static_cast<float>(gx0), 0.0f, 1.0f);
            const int32_t gxs[2] = {gx0, gx1};
            const float wxs[2] = {1.0f - fx, fx};

            const size_t pIdx = static_cast<size_t>(y) * static_cast<size_t>(w) +
                                static_cast<size_t>(x);
            const float pLuma = pixelLuma[pIdx];
            float sumX = 0.0f;
            float sumY = 0.0f;
            float sumW = 0.0f;

            for (int iy = 0; iy < 2; ++iy) {
                for (int ix = 0; ix < 2; ++ix) {
                    const size_t bIdx = static_cast<size_t>(gys[iy]) * static_cast<size_t>(gw) +
                                        static_cast<size_t>(gxs[ix]);
                    const float wSpatial = wxs[ix] * wys[iy];
                    const float wRange = std::exp(-std::fabs(pLuma - blockLuma[bIdx]) * 20.0f);
                    const float bw = wSpatial * wRange + 1e-6f * wSpatial;
                    sumX += grid[bIdx].x * bw;
                    sumY += grid[bIdx].y * bw;
                    sumW += bw;
                }
            }
            dense[pIdx] = (sumW > 1e-6f) ? FlowVec2{sumX / sumW, sumY / sumW} : FlowVec2{0.0f, 0.0f};
        }
    }
}

inline void splatBilinearFlow(int32_t w, int32_t h, float qx, float qy,
                              float dxToPrev, float dyToPrev,
                              float dxToCurr, float dyToCurr,
                              float weight,
                              std::vector<float>& sumToPrevX, std::vector<float>& sumToPrevY,
                              std::vector<float>& sumToCurrX, std::vector<float>& sumToCurrY,
                              std::vector<float>& sumW) {
    if (weight <= 0.0f) {
        return;
    }
    const int32_t x0 = static_cast<int32_t>(std::floor(qx));
    const int32_t y0 = static_cast<int32_t>(std::floor(qy));
    const float fx = qx - static_cast<float>(x0);
    const float fy = qy - static_cast<float>(y0);

    const int32_t xs[2] = {x0, x0 + 1};
    const int32_t ys[2] = {y0, y0 + 1};
    const float wx[2] = {1.0f - fx, fx};
    const float wy[2] = {1.0f - fy, fy};

    for (int iy = 0; iy < 2; ++iy) {
        if (ys[iy] < 0 || ys[iy] >= h) {
            continue;
        }
        const size_t row = static_cast<size_t>(ys[iy]) * static_cast<size_t>(w);
        for (int ix = 0; ix < 2; ++ix) {
            if (xs[ix] < 0 || xs[ix] >= w) {
                continue;
            }
            const float bw = weight * wx[ix] * wy[iy];
            if (bw <= 1e-7f) {
                continue;
            }
            const size_t idx = row + static_cast<size_t>(xs[ix]);
            sumToPrevX[idx] += dxToPrev * bw;
            sumToPrevY[idx] += dyToPrev * bw;
            sumToCurrX[idx] += dxToCurr * bw;
            sumToCurrY[idx] += dyToCurr * bw;
            sumW[idx] += bw;
        }
    }
}

}  // namespace

uint64_t computeLumaSignature8x8(const uint8_t* rgba, int32_t width, int32_t height) {
    if (rgba == nullptr || width <= 0 || height <= 0) {
        return 0ull;
    }
    uint64_t hash = kFnvOffsetBasis64;
    for (int32_t gy = 0; gy < 8; ++gy) {
        const int32_t py = clampInt(((gy * 2 + 1) * height) / 16, 0, height - 1);
        for (int32_t gx = 0; gx < 8; ++gx) {
            const int32_t px = clampInt(((gx * 2 + 1) * width) / 16, 0, width - 1);
            const size_t idx = (static_cast<size_t>(py) * static_cast<size_t>(width) +
                                static_cast<size_t>(px)) *
                               4u;
            // 6-bit quantized luma to resist 1-LSB dithering noise while separating distinct frames
            const uint32_t luma =
                (77u * rgba[idx + 0] + 150u * rgba[idx + 1] + 29u * rgba[idx + 2]) >> 10;
            hash ^= static_cast<uint64_t>(luma & 0x3Fu);
            hash *= kFnvPrime64;
        }
    }
    return hash;
}

float computeMeanLumaDiffRgba8(const uint8_t* prevRgba, const uint8_t* currRgba,
                               int32_t width, int32_t height) {
    if (prevRgba == nullptr || currRgba == nullptr || width <= 0 || height <= 0) {
        return 1.0f;
    }
    const int32_t stepX = std::max(1, width / 64);
    const int32_t stepY = std::max(1, height / 64);
    double sum = 0.0;
    int64_t count = 0;
    for (int32_t y = 0; y < height; y += stepY) {
        for (int32_t x = 0; x < width; x += stepX) {
            const size_t idx = (static_cast<size_t>(y) * static_cast<size_t>(width) +
                                static_cast<size_t>(x)) *
                               4u;
            const float l0 = rgbaToLuma01(prevRgba[idx], prevRgba[idx + 1], prevRgba[idx + 2]);
            const float l1 = rgbaToLuma01(currRgba[idx], currRgba[idx + 1], currRgba[idx + 2]);
            sum += static_cast<double>(std::fabs(l0 - l1));
            ++count;
        }
    }
    return count > 0 ? static_cast<float>(sum / static_cast<double>(count)) : 0.0f;
}

void computeLumaHistogramDistances(const float* lumaPrev, const float* lumaCurr,
                                   int32_t pixelCount,
                                   float& outBhattacharyya, float& outL1) {
    outBhattacharyya = 0.0f;
    outL1 = 0.0f;
    if (lumaPrev == nullptr || lumaCurr == nullptr || pixelCount <= 0) {
        return;
    }
    std::array<uint32_t, 256> h0{};
    std::array<uint32_t, 256> h1{};
    for (int32_t i = 0; i < pixelCount; ++i) {
        const int32_t b0 = clampInt(static_cast<int32_t>(lumaPrev[i] * 255.0f + 0.5f), 0, 255);
        const int32_t b1 = clampInt(static_cast<int32_t>(lumaCurr[i] * 255.0f + 0.5f), 0, 255);
        ++h0[static_cast<size_t>(b0)];
        ++h1[static_cast<size_t>(b1)];
    }

    const double invN = 1.0 / static_cast<double>(pixelCount);
    double bc = 0.0;
    double l1 = 0.0;
    for (size_t b = 0; b < 256u; ++b) {
        const double p = static_cast<double>(h0[b]) * invN;
        const double q = static_cast<double>(h1[b]) * invN;
        bc += std::sqrt(p * q);
        l1 += std::fabs(p - q);
    }
    outBhattacharyya = static_cast<float>(std::sqrt(std::max(0.0, 1.0 - std::min(1.0, bc))));
    outL1 = static_cast<float>(std::min(1.0, 0.5 * l1));
}

OpticalFlowGpuDescriptor getMaliSafeOpticalFlowShaderDescriptor() {
    OpticalFlowGpuDescriptor desc{};
    desc.subgroupSizeAgnostic = true;
    desc.maliWave16Safe = true;
    desc.requiresVulkanMemoryModel = false;
    desc.workgroupSizeX = 8;
    desc.workgroupSizeY = 8;
    desc.maxSubgroupsPerWorkgroup = 8;
    desc.entryPoint = "main";
    desc.notes =
        "Clean-room subgroup-size-agnostic 8x8 SAD reduction supporting gl_SubgroupSize 8/16/32/64 "
        "(fixes Mali subgroup-16 4-wave reduction bug where waveLaneCount == 32 skips 2 waves) "
        "without requiring VulkanMemoryModel.";
    desc.glsl450ComputeSource =
        "#version 450\n"
        "#extension GL_KHR_shader_subgroup_arithmetic : enable\n"
        "layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;\n"
        "layout(binding = 0, r16f) uniform readonly image2D uPrevLuma;\n"
        "layout(binding = 1, r16f) uniform readonly image2D uCurrLuma;\n"
        "layout(binding = 2, rg16f) uniform writeonly image2D uFlowOut;\n"
        "layout(push_constant) uniform FlowPC {\n"
        "    ivec2 imgSize;\n"
        "    int searchRadius;\n"
        "    int reserved;\n"
        "} pc;\n"
        "shared float sWaveSad[8];\n"
        "float reduceWorkgroupSum(float laneVal) {\n"
        "    uint lid = gl_LocalInvocationIndex;\n"
        "    float subSum = subgroupAdd(laneVal);\n"
        "    if (subgroupElect()) {\n"
        "        sWaveSad[gl_SubgroupID] = subSum;\n"
        "    }\n"
        "    barrier();\n"
        "    uint numWaves = (64u + gl_SubgroupSize - 1u) / gl_SubgroupSize;\n"
        "    float total = 0.0;\n"
        "    for (uint w = 0u; w < numWaves && w < 8u; ++w) {\n"
        "        total += sWaveSad[w];\n"
        "    }\n"
        "    barrier();\n"
        "    return total;\n"
        "}\n"
        "void main() {\n"
        "    ivec2 base = ivec2(gl_WorkGroupID.xy) * 8;\n"
        "    ivec2 px = clamp(base + ivec2(gl_LocalInvocationID.xy), ivec2(0), pc.imgSize - 1);\n"
        "    float refLuma = imageLoad(uPrevLuma, px).r;\n"
        "    float bestSad = 1e20;\n"
        "    ivec2 bestVec = ivec2(0);\n"
        "    int r = clamp(pc.searchRadius, 1, 8);\n"
        "    for (int dy = -r; dy <= r; ++dy) {\n"
        "        for (int dx = -r; dx <= r; ++dx) {\n"
        "            ivec2 qx = clamp(px + ivec2(dx, dy), ivec2(0), pc.imgSize - 1);\n"
        "            float diff = abs(refLuma - imageLoad(uCurrLuma, qx).r);\n"
        "            float blockSad = reduceWorkgroupSum(diff);\n"
        "            if (blockSad < bestSad) {\n"
        "                bestSad = blockSad;\n"
        "                bestVec = ivec2(dx, dy);\n"
        "            }\n"
        "        }\n"
        "    }\n"
        "    if (gl_LocalInvocationIndex == 0u) {\n"
        "        imageStore(uFlowOut, ivec2(gl_WorkGroupID.xy), vec4(vec2(bestVec), 0.0, 1.0));\n"
        "    }\n"
        "}\n";
    return desc;
}

OpticalFlowFrameGenerator::OpticalFlowFrameGenerator() = default;

OpticalFlowFrameGenerator::~OpticalFlowFrameGenerator() {
    release();
}

bool OpticalFlowFrameGenerator::init(const OpticalFlowConfig& config) {
    config_ = config;
    config_.width = clampInt(config_.width, kMinFrameDim, kMaxFrameDim);
    config_.height = clampInt(config_.height, kMinFrameDim, kMaxFrameDim);
    config_.blockSize = clampInt(config_.blockSize, 2, 16);
    config_.searchRadius = clampInt(config_.searchRadius, 1, 16);
    config_.sceneCutThreshold = clampFloat(config_.sceneCutThreshold, 0.05f, 1.0f);
    config_.duplicateDiffThreshold = clampFloat(config_.duplicateDiffThreshold, 0.0f, 0.1f);
    config_.occlusionThreshold = clampFloat(config_.occlusionThreshold, 0.25f, 8.0f);
    emaMeanFrameDiff_ = -1.0f;
    initialized_ = true;
    return true;
}

void OpticalFlowFrameGenerator::resetTemporalState() {
    emaMeanFrameDiff_ = -1.0f;
}

void OpticalFlowFrameGenerator::release() {
    initialized_ = false;
    emaMeanFrameDiff_ = -1.0f;
}

void OpticalFlowFrameGenerator::buildGaussianLumaPyramid(const uint8_t* rgba, int32_t w, int32_t h,
                                                         LumaPyramid& outPyramid) const {
    outPyramid.widths[0] = w;
    outPyramid.heights[0] = h;
    const size_t n0 = static_cast<size_t>(w) * static_cast<size_t>(h);
    outPyramid.levels[0].resize(n0);
    for (size_t i = 0; i < n0; ++i) {
        outPyramid.levels[0][i] = rgbaToLuma01(rgba[i * 4 + 0], rgba[i * 4 + 1], rgba[i * 4 + 2]);
    }
    for (int32_t lvl = 1; lvl < LumaPyramid::kLevels; ++lvl) {
        downsampleGaussian2x(outPyramid.levels[lvl - 1],
                             outPyramid.widths[lvl - 1],
                             outPyramid.heights[lvl - 1],
                             outPyramid.levels[lvl],
                             outPyramid.widths[lvl],
                             outPyramid.heights[lvl]);
    }
}

void OpticalFlowFrameGenerator::estimateOneWayPyramidalFlow(const LumaPyramid& srcPyr,
                                                            const LumaPyramid& dstPyr,
                                                            std::vector<FlowVec2>& denseFlow) const {
    std::vector<FlowVec2> prevLevelDense;
    int32_t prevW = 0;
    int32_t prevH = 0;

    for (int32_t lvl = LumaPyramid::kLevels - 1; lvl >= 0; --lvl) {
        const int32_t w = srcPyr.widths[lvl];
        const int32_t h = srcPyr.heights[lvl];
        const auto& src = srcPyr.levels[lvl];
        const auto& dst = dstPyr.levels[lvl];

        const int32_t blk = (lvl == 0) ? config_.blockSize : std::max(2, config_.blockSize / 2);
        const int32_t gw = std::max(1, (w + blk - 1) / blk);
        const int32_t gh = std::max(1, (h + blk - 1) / blk);
        const int32_t radius = (lvl == LumaPyramid::kLevels - 1)
                                   ? config_.searchRadius
                                   : std::max(2, config_.searchRadius / 2);

        std::vector<FlowVec2> blockGrid(static_cast<size_t>(gw) * static_cast<size_t>(gh));
        std::vector<float> blockLuma(static_cast<size_t>(gw) * static_cast<size_t>(gh), 0.0f);

        for (int32_t by = 0; by < gh; ++by) {
            const int32_t y0 = by * blk;
            const int32_t y1 = std::min(h, y0 + blk);
            const float cy = 0.5f * static_cast<float>(y0 + y1 - 1);

            for (int32_t bx = 0; bx < gw; ++bx) {
                const int32_t x0 = bx * blk;
                const int32_t x1 = std::min(w, x0 + blk);
                const float cx = 0.5f * static_cast<float>(x0 + x1 - 1);

                float sumLuma = 0.0f;
                int32_t blkPx = 0;
                for (int32_t yy = y0; yy < y1; ++yy) {
                    const float* row = &src[static_cast<size_t>(yy) * static_cast<size_t>(w)];
                    for (int32_t xx = x0; xx < x1; ++xx) {
                        sumLuma += row[xx];
                        ++blkPx;
                    }
                }
                blockLuma[static_cast<size_t>(by) * static_cast<size_t>(gw) +
                          static_cast<size_t>(bx)] =
                    (blkPx > 0) ? (sumLuma / static_cast<float>(blkPx)) : 0.0f;

                // Predict coarse vector from level + 1 (scaled by 2x).
                int32_t predDx = 0;
                int32_t predDy = 0;
                if (!prevLevelDense.empty() && prevW > 0 && prevH > 0) {
                    const FlowVec2 coarse =
                        sampleFlowBilinear(prevLevelDense, prevW, prevH, cx * 0.5f, cy * 0.5f);
                    predDx = static_cast<int32_t>(std::lround(coarse.x * 2.0f));
                    predDy = static_cast<int32_t>(std::lround(coarse.y * 2.0f));
                }

                // Evaluate stationary (0,0) first; add small L1 motion-length regularization so
                // flat/disoccluded blocks prefer the smallest valid displacement over far corners.
                float bestSad = computeBlockSad(src, dst, w, h, x0, y0, x1, y1, 0, 0);
                int32_t bestDx = 0;
                int32_t bestDy = 0;
                const float motionPenaltyUnit =
                    1e-4f * static_cast<float>((x1 - x0) * (y1 - y0));

                for (int32_t sy = -radius; sy <= radius; ++sy) {
                    const int32_t candDy = predDy + sy;
                    for (int32_t sx = -radius; sx <= radius; ++sx) {
                        const int32_t candDx = predDx + sx;
                        if (candDx == 0 && candDy == 0) {
                            continue;
                        }
                        const float distReg =
                            motionPenaltyUnit *
                            static_cast<float>(std::abs(candDx) + std::abs(candDy));
                        const float sad =
                            computeBlockSad(src, dst, w, h, x0, y0, x1, y1, candDx, candDy) +
                            distReg;
                        if (sad < bestSad) {
                            bestSad = sad;
                            bestDx = candDx;
                            bestDy = candDy;
                        }
                    }
                }

                // Sub-pixel Lucas-Kanade refinement around the best integer SAD match.
                const FlowVec2 refined = refineBlockLucasKanade(
                    src, dst, w, h, x0, y0, x1, y1,
                    {static_cast<float>(bestDx), static_cast<float>(bestDy)});
                blockGrid[static_cast<size_t>(by) * static_cast<size_t>(gw) +
                          static_cast<size_t>(bx)] = refined;
            }
        }

        // Edge-aware bilateral flow filtering preserves small moving objects without bleeding.
        edgeAwareFilter3x3Flow(blockGrid, blockLuma, gw, gh);

        std::vector<FlowVec2> currentDense;
        upsampleBlockFlowJointBilateral(blockGrid, blockLuma, gw, gh, blk, src, w, h, currentDense);
        prevLevelDense.swap(currentDense);
        prevW = w;
        prevH = h;
    }

    denseFlow.swap(prevLevelDense);
}

void OpticalFlowFrameGenerator::estimateBidirectionalFlow(const LumaPyramid& pyrPrev,
                                                          const LumaPyramid& pyrCurr,
                                                          std::vector<FlowVec2>& flow01,
                                                          std::vector<FlowVec2>& flow10) const {
    estimateOneWayPyramidalFlow(pyrPrev, pyrCurr, flow01);
    estimateOneWayPyramidalFlow(pyrCurr, pyrPrev, flow10);
}

FrameSynthesisResult OpticalFlowFrameGenerator::synthesizeIntermediateFrame(
    const uint8_t* prevRgba,
    const uint8_t* currRgba,
    uint8_t* outRgba,
    int32_t width,
    int32_t height,
    float alpha) {
    const auto tStart = std::chrono::steady_clock::now();
    FrameSynthesisResult res{};
    res.isSimpleLinearBlend = false;

    if (!initialized_) {
        res.ok = false;
        res.reason = "optical_flow_not_initialized";
        return res;
    }
    if (prevRgba == nullptr || currRgba == nullptr || outRgba == nullptr ||
        width < kMinFrameDim || height < kMinFrameDim ||
        width > kMaxFrameDim || height > kMaxFrameDim) {
        res.ok = false;
        res.reason = "invalid_frame_buffers_or_dimensions";
        return res;
    }

    const float clampedAlpha = clampFloat(alpha, 0.05f, 0.95f);
    const size_t pixelCount = static_cast<size_t>(width) * static_cast<size_t>(height);
    const size_t byteCount = pixelCount * 4u;

    // 1. Fast 8x8 FNV-1a luma signature + near-zero diff duplicate detector
    res.prevSignature = computeLumaSignature8x8(prevRgba, width, height);
    res.currSignature = computeLumaSignature8x8(currRgba, width, height);
    res.meanFrameDiff = computeMeanLumaDiffRgba8(prevRgba, currRgba, width, height);

    if (res.prevSignature == res.currSignature &&
        res.meanFrameDiff <= config_.duplicateDiffThreshold) {
        std::memcpy(outRgba, currRgba, byteCount);
        res.ok = true;
        res.synthesized = false;
        res.duplicateFrameDetected = true;
        res.reason = "duplicate_frame_bypass";
        res.elapsedMs = std::chrono::duration<double, std::milli>(
                            std::chrono::steady_clock::now() - tStart)
                            .count();
        return res;
    }

    // 2. Build 3-level Gaussian luma pyramids
    LumaPyramid pyrPrev;
    LumaPyramid pyrCurr;
    buildGaussianLumaPyramid(prevRgba, width, height, pyrPrev);
    buildGaussianLumaPyramid(currRgba, width, height, pyrCurr);

    // 3. Scene-Cut Detector: 256-bin luma histogram Bhattacharyya/L1 + SAD jump check
    float bhattDist = 0.0f;
    float l1Dist = 0.0f;
    computeLumaHistogramDistances(pyrPrev.levels[0].data(), pyrCurr.levels[0].data(),
                                  static_cast<int32_t>(pixelCount), bhattDist, l1Dist);
    res.histogramDistance = bhattDist;
    res.l1HistogramDistance = l1Dist;

    const bool histCut = (bhattDist >= config_.sceneCutThreshold) ||
                         (l1Dist >= config_.sceneCutThreshold);
    const bool sadJumpCut = (emaMeanFrameDiff_ > 0.01f) &&
                            (res.meanFrameDiff > std::max(0.28f, emaMeanFrameDiff_ * 4.0f)) &&
                            (bhattDist >= config_.sceneCutThreshold * 0.55f);

    if (histCut || sadJumpCut) {
        std::memcpy(outRgba, currRgba, byteCount);
        emaMeanFrameDiff_ = -1.0f;  // Reset temporal baseline on cut
        res.ok = true;
        res.synthesized = false;
        res.sceneCutDetected = true;
        res.reason = histCut ? "scene_cut_histogram_bypass" : "scene_cut_sad_jump_bypass";
        res.elapsedMs = std::chrono::duration<double, std::milli>(
                            std::chrono::steady_clock::now() - tStart)
                            .count();
        return res;
    }

    emaMeanFrameDiff_ = (emaMeanFrameDiff_ < 0.0f)
                            ? res.meanFrameDiff
                            : (0.80f * emaMeanFrameDiff_ + 0.20f * res.meanFrameDiff);

    // 4. Coarse-to-fine pyramidal bidirectional optical flow (F_01 and F_10)
    std::vector<FlowVec2> flow01;
    std::vector<FlowVec2> flow10;
    estimateBidirectionalFlow(pyrPrev, pyrCurr, flow01, flow10);

    // 5. Forward-Backward flow consistency occlusion detector:
    //    |F_01(x) + F_10(x + F_01(x))| > occlusionThreshold
    std::vector<uint8_t> occPrev(pixelCount, 0u);
    std::vector<uint8_t> occCurr(pixelCount, 0u);
    int64_t occludedCount = 0;
    double flowMagSum = 0.0;

    for (int32_t y = 0; y < height; ++y) {
        for (int32_t x = 0; x < width; ++x) {
            const size_t idx = static_cast<size_t>(y) * static_cast<size_t>(width) +
                               static_cast<size_t>(x);
            const FlowVec2 f01 = flow01[idx];
            const float mag01 = std::sqrt(f01.x * f01.x + f01.y * f01.y);
            flowMagSum += static_cast<double>(mag01);

            const float nx01 = static_cast<float>(x) + f01.x;
            const float ny01 = static_cast<float>(y) + f01.y;
            const bool outOfBounds01 =
                (nx01 < 0.0f || ny01 < 0.0f ||
                 nx01 > static_cast<float>(width - 1) || ny01 > static_cast<float>(height - 1));
            const FlowVec2 bAt01 = sampleFlowBilinear(flow10, width, height, nx01, ny01);
            const float fbErr = std::sqrt((f01.x + bAt01.x) * (f01.x + bAt01.x) +
                                          (f01.y + bAt01.y) * (f01.y + bAt01.y));
            const float adaptiveThr01 = std::max(config_.occlusionThreshold, 0.15f * mag01 + 1.0f);
            if (outOfBounds01 || fbErr > adaptiveThr01) {
                occPrev[idx] = 1u;
                ++occludedCount;
            }

            const FlowVec2 f10 = flow10[idx];
            const float mag10 = std::sqrt(f10.x * f10.x + f10.y * f10.y);
            const float nx10 = static_cast<float>(x) + f10.x;
            const float ny10 = static_cast<float>(y) + f10.y;
            const bool outOfBounds10 =
                (nx10 < 0.0f || ny10 < 0.0f ||
                 nx10 > static_cast<float>(width - 1) || ny10 > static_cast<float>(height - 1));
            const FlowVec2 fAt10 = sampleFlowBilinear(flow01, width, height, nx10, ny10);
            const float bfErr = std::sqrt((f10.x + fAt10.x) * (f10.x + fAt10.x) +
                                          (f10.y + fAt10.y) * (f10.y + fAt10.y));
            const float adaptiveThr10 = std::max(config_.occlusionThreshold, 0.15f * mag10 + 1.0f);
            if (outOfBounds10 || bfErr > adaptiveThr10) {
                occCurr[idx] = 1u;
            }
        }
    }

    res.occlusionRatio = static_cast<float>(static_cast<double>(occludedCount) /
                                            static_cast<double>(std::max<size_t>(1u, pixelCount)));
    res.meanFlowMagnitude = static_cast<float>(flowMagSum /
                                               static_cast<double>(std::max<size_t>(1u, pixelCount)));

    // 6. Forward-splat intermediate motion fields (t -> 0 and t -> 1) with photometric +
    //    foreground motion priority weighting so moving objects land cleanly at time `alpha`
    //    even when displacement exceeds object size, then warp prev & curr with occlusion-aware
    //    fusion.
    std::vector<float> sumToPrevX(pixelCount, 0.0f);
    std::vector<float> sumToPrevY(pixelCount, 0.0f);
    std::vector<float> sumToCurrX(pixelCount, 0.0f);
    std::vector<float> sumToCurrY(pixelCount, 0.0f);
    std::vector<float> sumWeight(pixelCount, 0.0f);

    for (int32_t y = 0; y < height; ++y) {
        for (int32_t x = 0; x < width; ++x) {
            const size_t idx = static_cast<size_t>(y) * static_cast<size_t>(width) +
                               static_cast<size_t>(x);

            // Splat non-occluded forward flow F_01 from prev(x,y) to intermediate q = p + alpha*F_01
            if (occPrev[idx] == 0u) {
                const FlowVec2 f01 = flow01[idx];
                const float l0 = pyrPrev.levels[0][idx];
                const float l1 = sampleLumaBilinear(
                    pyrCurr.levels[0], width, height,
                    static_cast<float>(x) + f01.x, static_cast<float>(y) + f01.y);
                const float photoConf = std::exp(-std::fabs(l0 - l1) * 14.0f);
                const float mag = std::sqrt(f01.x * f01.x + f01.y * f01.y);
                // Prioritize moving foreground pixels over static background during splat overlap
                const float fgBoost = 1.0f + std::min(12.0f, mag * 2.5f);
                const float wSplat = photoConf * fgBoost * (1.0f - clampedAlpha);
                splatBilinearFlow(width, height,
                                  static_cast<float>(x) + clampedAlpha * f01.x,
                                  static_cast<float>(y) + clampedAlpha * f01.y,
                                  -clampedAlpha * f01.x, -clampedAlpha * f01.y,
                                  (1.0f - clampedAlpha) * f01.x, (1.0f - clampedAlpha) * f01.y,
                                  wSplat,
                                  sumToPrevX, sumToPrevY, sumToCurrX, sumToCurrY, sumWeight);
            }

            // Splat non-occluded backward flow F_10 from curr(x,y) to q = p + (1-alpha)*F_10
            if (occCurr[idx] == 0u) {
                const FlowVec2 f10 = flow10[idx];
                const float l1 = pyrCurr.levels[0][idx];
                const float l0 = sampleLumaBilinear(
                    pyrPrev.levels[0], width, height,
                    static_cast<float>(x) + f10.x, static_cast<float>(y) + f10.y);
                const float photoConf = std::exp(-std::fabs(l1 - l0) * 14.0f);
                const float mag = std::sqrt(f10.x * f10.x + f10.y * f10.y);
                const float fgBoost = 1.0f + std::min(12.0f, mag * 2.5f);
                const float wSplat = photoConf * fgBoost * clampedAlpha;
                splatBilinearFlow(width, height,
                                  static_cast<float>(x) + (1.0f - clampedAlpha) * f10.x,
                                  static_cast<float>(y) + (1.0f - clampedAlpha) * f10.y,
                                  clampedAlpha * f10.x, clampedAlpha * f10.y,
                                  -(1.0f - clampedAlpha) * f10.x, -(1.0f - clampedAlpha) * f10.y,
                                  wSplat,
                                  sumToPrevX, sumToPrevY, sumToCurrX, sumToCurrY, sumWeight);
            }
        }
    }

    // 7. Occlusion-weighted bidirectional warp & fusion
    for (int32_t y = 0; y < height; ++y) {
        for (int32_t x = 0; x < width; ++x) {
            const size_t idx = static_cast<size_t>(y) * static_cast<size_t>(width) +
                               static_cast<size_t>(x);
            float dx0 = 0.0f;
            float dy0 = 0.0f;
            float dx1 = 0.0f;
            float dy1 = 0.0f;

            if (sumWeight[idx] > 1e-5f) {
                const float invW = 1.0f / sumWeight[idx];
                dx0 = sumToPrevX[idx] * invW;
                dy0 = sumToPrevY[idx] * invW;
                dx1 = sumToCurrX[idx] * invW;
                dy1 = sumToCurrY[idx] * invW;
            } else {
                // Disoccluded background hole:
                // - occCurr && !occPrev => prev(x) moved away, curr(x) is newly revealed background.
                // - occPrev && !occCurr => curr(x) has not arrived yet, prev(x) is visible background.
                // - Otherwise fall back to smaller motion magnitude (background view).
                const uint8_t* bgSrc = nullptr;
                if (occCurr[idx] != 0u && occPrev[idx] == 0u) {
                    bgSrc = currRgba;
                } else if (occPrev[idx] != 0u && occCurr[idx] == 0u) {
                    bgSrc = prevRgba;
                } else {
                    const float mag01 = std::sqrt(flow01[idx].x * flow01[idx].x +
                                                  flow01[idx].y * flow01[idx].y);
                    const float mag10 = std::sqrt(flow10[idx].x * flow10[idx].x +
                                                  flow10[idx].y * flow10[idx].y);
                    bgSrc = (mag10 < mag01) ? currRgba : prevRgba;
                }
                const size_t outIdx = idx * 4u;
                for (int c = 0; c < 4; ++c) {
                    outRgba[outIdx + c] = bgSrc[outIdx + c];
                }
                continue;
            }

            const float sx0 = static_cast<float>(x) + dx0;
            const float sy0 = static_cast<float>(y) + dy0;
            const float sx1 = static_cast<float>(x) + dx1;
            const float sy1 = static_cast<float>(y) + dy1;

            const int32_t ix0 = clampInt(static_cast<int32_t>(std::lround(sx0)), 0, width - 1);
            const int32_t iy0 = clampInt(static_cast<int32_t>(std::lround(sy0)), 0, height - 1);
            const int32_t ix1 = clampInt(static_cast<int32_t>(std::lround(sx1)), 0, width - 1);
            const int32_t iy1 = clampInt(static_cast<int32_t>(std::lround(sy1)), 0, height - 1);

            const bool visPrev =
                (sx0 >= 0.0f && sy0 >= 0.0f &&
                 sx0 <= static_cast<float>(width - 1) && sy0 <= static_cast<float>(height - 1)) &&
                (occPrev[static_cast<size_t>(iy0) * static_cast<size_t>(width) +
                         static_cast<size_t>(ix0)] == 0u);
            const bool visCurr =
                (sx1 >= 0.0f && sy1 >= 0.0f &&
                 sx1 <= static_cast<float>(width - 1) && sy1 <= static_cast<float>(height - 1)) &&
                (occCurr[static_cast<size_t>(iy1) * static_cast<size_t>(width) +
                         static_cast<size_t>(ix1)] == 0u);

            float cPrev[4];
            float cCurr[4];
            sampleRgba8Bilinear(prevRgba, width, height, sx0, sy0, cPrev);
            sampleRgba8Bilinear(currRgba, width, height, sx1, sy1, cCurr);

            float wPrev = 1.0f - clampedAlpha;
            float wCurr = clampedAlpha;
            if (visPrev && !visCurr) {
                // Occluded in curr -> use non-occluded prev cleanly (no ghost smear)
                wPrev = 1.0f;
                wCurr = 0.0f;
            } else if (!visPrev && visCurr) {
                // Occluded in prev -> use non-occluded curr cleanly (no ghost smear)
                wPrev = 0.0f;
                wCurr = 1.0f;
            } else if (!visPrev && !visCurr) {
                // Both occluded: prefer whichever frame is closer in time
                if (clampedAlpha < 0.5f) {
                    wPrev = 1.0f;
                    wCurr = 0.0f;
                } else {
                    wPrev = 0.0f;
                    wCurr = 1.0f;
                }
            }

            const float norm = std::max(1e-6f, wPrev + wCurr);
            const size_t outIdx = idx * 4u;
            for (int c = 0; c < 4; ++c) {
                const float val = (wPrev * cPrev[c] + wCurr * cCurr[c]) / norm;
                outRgba[outIdx + c] =
                    static_cast<uint8_t>(clampFloat(val + 0.5f, 0.0f, 255.0f));
            }
        }
    }

    res.ok = true;
    res.synthesized = true;
    res.reason = "motion_compensated_synthesized";
    res.elapsedMs = std::chrono::duration<double, std::milli>(
                        std::chrono::steady_clock::now() - tStart)
                        .count();
    return res;
}

}  // namespace smoothnya::gfx
