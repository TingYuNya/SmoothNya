#include "ncnn_upscaler.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <fstream>
#include <limits>

#ifdef SMOOTHNYA_WITH_NCNN
#include <ncnn/gpu.h>
#include <ncnn/mat.h>
#include <ncnn/net.h>
#endif

namespace smoothnya::gfx {

namespace {

constexpr int32_t kMinDim = 16;
constexpr int32_t kMaxDim = 4096;
constexpr uint32_t kSnnMagic = 0x574E4E53u;  // "SNNW" little-endian
constexpr uint32_t kSnnVersion = 1u;

inline float clamp01(float v) {
    if (!std::isfinite(v)) {
        return 0.0f;
    }
    return std::max(0.0f, std::min(1.0f, v));
}

inline int32_t clampIndex(int32_t idx, int32_t maxExclusive) {
    if (idx < 0) {
        return 0;
    }
    if (idx >= maxExclusive) {
        return maxExclusive - 1;
    }
    return idx;
}

// IEEE-754 float32 -> float16 -> float32 round-trip helper for honest FP16 arithmetic simulation
// in the pure-C++17 fallback runtime when useFp16Arithmetic is enabled.
inline float quantizeFp16(float value) {
    if (!std::isfinite(value)) {
        return 0.0f;
    }
    uint32_t bits = 0;
    std::memcpy(&bits, &value, sizeof(bits));
    const uint32_t sign = (bits >> 16) & 0x8000u;
    int32_t exp = static_cast<int32_t>((bits >> 23) & 0xFFu) - 127;
    const uint32_t mant = bits & 0x007FFFFFu;

    uint16_t h = 0;
    if (exp > 15) {
        h = static_cast<uint16_t>(sign | 0x7BFFu);  // clamp to FP16 finite max
    } else if (exp < -14) {
        h = static_cast<uint16_t>(sign);  // flush tiny subnormals to zero (DAZ/FTZ)
    } else {
        const uint32_t hExp = static_cast<uint32_t>(exp + 15) << 10;
        const uint32_t hMant = mant >> 13;
        h = static_cast<uint16_t>(sign | hExp | hMant);
    }

    const uint32_t outSign = static_cast<uint32_t>(h & 0x8000u) << 16;
    const uint32_t outExpBits = (h >> 10) & 0x1Fu;
    const uint32_t outMantBits = h & 0x03FFu;
    uint32_t outBits = outSign;
    if (outExpBits > 0u && outExpBits < 31u) {
        const uint32_t fExp = (outExpBits + 112u) << 23;
        const uint32_t fMant = outMantBits << 13;
        outBits |= fExp | fMant;
    }
    float out = 0.0f;
    std::memcpy(&out, &outBits, sizeof(out));
    return out;
}

inline float catmullRomWeightLocal(float x) {
    const float ax = std::fabs(x);
    if (ax < 1.0f) {
        return (1.5f * ax - 2.5f) * ax * ax + 1.0f;
    }
    if (ax < 2.0f) {
        return ((-0.5f * ax + 2.5f) * ax - 4.0f) * ax + 2.0f;
    }
    return 0.0f;
}

void bicubicUpscalePlane2x(const std::vector<float>& src, int32_t srcW, int32_t srcH,
                           std::vector<float>& dst) {
    const int32_t dstW = srcW * 2;
    const int32_t dstH = srcH * 2;
    dst.resize(static_cast<size_t>(dstW) * static_cast<size_t>(dstH));

    for (int32_t dy = 0; dy < dstH; ++dy) {
        const float sy = (static_cast<float>(dy) + 0.5f) * 0.5f - 0.5f;
        const int32_t iy = static_cast<int32_t>(std::floor(sy));
        const float fy = sy - static_cast<float>(iy);
        float wy[4];
        int32_t py[4];
        for (int32_t j = -1; j <= 2; ++j) {
            wy[j + 1] = catmullRomWeightLocal(static_cast<float>(j) - fy);
            py[j + 1] = clampIndex(iy + j, srcH);
        }

        for (int32_t dx = 0; dx < dstW; ++dx) {
            const float sx = (static_cast<float>(dx) + 0.5f) * 0.5f - 0.5f;
            const int32_t ix = static_cast<int32_t>(std::floor(sx));
            const float fx = sx - static_cast<float>(ix);

            float wx[4];
            int32_t px[4];
            for (int32_t i = -1; i <= 2; ++i) {
                wx[i + 1] = catmullRomWeightLocal(static_cast<float>(i) - fx);
                px[i + 1] = clampIndex(ix + i, srcW);
            }

            float sum = 0.0f;
            float wSum = 0.0f;
            for (int32_t ry = 0; ry < 4; ++ry) {
                const float* row = &src[static_cast<size_t>(py[ry]) * static_cast<size_t>(srcW)];
                const float wRow = wy[ry];
                for (int32_t rx = 0; rx < 4; ++rx) {
                    const float w = wRow * wx[rx];
                    sum += row[px[rx]] * w;
                    wSum += w;
                }
            }
            dst[static_cast<size_t>(dy) * static_cast<size_t>(dstW) + static_cast<size_t>(dx)] =
                (wSum > 1e-6f) ? (sum / wSum) : 0.0f;
        }
    }
}

void rgbToYCbCrPlanes(const float* srcRgba, int32_t w, int32_t h,
                      std::vector<float>& yPlane,
                      std::vector<float>& cbPlane,
                      std::vector<float>& crPlane) {
    const size_t count = static_cast<size_t>(w) * static_cast<size_t>(h);
    yPlane.resize(count);
    cbPlane.resize(count);
    crPlane.resize(count);

    // BT.709 full-range luma / chroma transform
    for (size_t i = 0; i < count; ++i) {
        const float r = clamp01(srcRgba[i * 4 + 0]);
        const float g = clamp01(srcRgba[i * 4 + 1]);
        const float b = clamp01(srcRgba[i * 4 + 2]);
        const float y = 0.2126f * r + 0.7152f * g + 0.0722f * b;
        const float cb = (b - y) / 1.8556f;
        const float cr = (r - y) / 1.5748f;
        yPlane[i] = y;
        cbPlane[i] = cb;
        crPlane[i] = cr;
    }
}

void yCbCrPlanesToRgbaFloat(const std::vector<float>& yPlane,
                            const std::vector<float>& cbPlane,
                            const std::vector<float>& crPlane,
                            int32_t w, int32_t h,
                            float* dstRgba) {
    const size_t count = static_cast<size_t>(w) * static_cast<size_t>(h);
    for (size_t i = 0; i < count; ++i) {
        const float y = clamp01(yPlane[i]);
        const float cb = cbPlane[i];
        const float cr = crPlane[i];
        const float r = clamp01(y + 1.5748f * cr);
        const float g = clamp01(y - 0.187324f * cb - 0.468124f * cr);
        const float b = clamp01(y + 1.8556f * cb);
        dstRgba[i * 4 + 0] = r;
        dstRgba[i * 4 + 1] = g;
        dstRgba[i * 4 + 2] = b;
        dstRgba[i * 4 + 3] = 1.0f;
    }
}

void conv2dForward(const std::vector<float>& input, int32_t inC, int32_t h, int32_t w,
                   const Conv2dLayer& layer, bool simulateFp16,
                   std::vector<float>& output) {
    const int32_t outC = layer.outChannels;
    const int32_t k = layer.kernelSize;
    const int32_t pad = k / 2;
    const size_t planeSize = static_cast<size_t>(h) * static_cast<size_t>(w);
    output.assign(static_cast<size_t>(outC) * planeSize, 0.0f);

    for (int32_t oc = 0; oc < outC; ++oc) {
        float* outPlane = &output[static_cast<size_t>(oc) * planeSize];
        const float biasVal = (oc < static_cast<int32_t>(layer.bias.size())) ? layer.bias[oc] : 0.0f;
        const float alphaVal =
            (layer.hasPrelu && oc < static_cast<int32_t>(layer.preluAlpha.size()))
                ? layer.preluAlpha[oc]
                : 0.0f;

        for (int32_t y = 0; y < h; ++y) {
            for (int32_t x = 0; x < w; ++x) {
                float acc = biasVal;
                for (int32_t ic = 0; ic < inC; ++ic) {
                    const float* inPlane = &input[static_cast<size_t>(ic) * planeSize];
                    const size_t wBase =
                        (static_cast<size_t>(oc) * static_cast<size_t>(inC) +
                         static_cast<size_t>(ic)) *
                        static_cast<size_t>(k) * static_cast<size_t>(k);

                    if (k == 1) {
                        acc += inPlane[static_cast<size_t>(y) * static_cast<size_t>(w) +
                                       static_cast<size_t>(x)] *
                               layer.weights[wBase];
                    } else {
                        for (int32_t ky = 0; ky < k; ++ky) {
                            const int32_t sy = clampIndex(y + ky - pad, h);
                            const float* inRow = &inPlane[static_cast<size_t>(sy) * static_cast<size_t>(w)];
                            const size_t wRow = wBase + static_cast<size_t>(ky) * static_cast<size_t>(k);
                            for (int32_t kx = 0; kx < k; ++kx) {
                                const int32_t sx = clampIndex(x + kx - pad, w);
                                acc += inRow[sx] * layer.weights[wRow + static_cast<size_t>(kx)];
                            }
                        }
                    }
                }

                if (layer.residualAddInput && oc < inC) {
                    acc += input[static_cast<size_t>(oc) * planeSize +
                                 static_cast<size_t>(y) * static_cast<size_t>(w) +
                                 static_cast<size_t>(x)];
                }

                if (layer.hasPrelu && acc < 0.0f) {
                    acc *= alphaVal;
                }

                if (simulateFp16) {
                    acc = quantizeFp16(acc);
                }

                outPlane[static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x)] =
                    acc;
            }
        }
    }
}

void pixelShuffle2x(const std::vector<float>& subpixel4Ch, int32_t srcW, int32_t srcH,
                    std::vector<float>& out2x) {
    const int32_t dstW = srcW * 2;
    const int32_t dstH = srcH * 2;
    const size_t srcPlane = static_cast<size_t>(srcW) * static_cast<size_t>(srcH);
    out2x.resize(static_cast<size_t>(dstW) * static_cast<size_t>(dstH));

    // Sub-pixel channel order: c = subY * 2 + subX  (0: TL, 1: TR, 2: BL, 3: BR)
    for (int32_t y = 0; y < srcH; ++y) {
        for (int32_t x = 0; x < srcW; ++x) {
            const size_t idx = static_cast<size_t>(y) * static_cast<size_t>(srcW) +
                               static_cast<size_t>(x);
            const float v00 = subpixel4Ch[0 * srcPlane + idx];
            const float v01 = subpixel4Ch[1 * srcPlane + idx];
            const float v10 = subpixel4Ch[2 * srcPlane + idx];
            const float v11 = subpixel4Ch[3 * srcPlane + idx];

            const size_t row0 = static_cast<size_t>(y * 2) * static_cast<size_t>(dstW);
            const size_t row1 = static_cast<size_t>(y * 2 + 1) * static_cast<size_t>(dstW);
            out2x[row0 + static_cast<size_t>(x * 2)] = v00;
            out2x[row0 + static_cast<size_t>(x * 2 + 1)] = v01;
            out2x[row1 + static_cast<size_t>(x * 2)] = v10;
            out2x[row1 + static_cast<size_t>(x * 2 + 1)] = v11;
        }
    }
}

void setKernel3x3(Conv2dLayer& layer, int32_t oc, int32_t ic, const float k3[9]) {
    const size_t base =
        (static_cast<size_t>(oc) * static_cast<size_t>(layer.inChannels) +
         static_cast<size_t>(ic)) *
        9u;
    for (size_t i = 0; i < 9u; ++i) {
        layer.weights[base + i] = k3[i];
    }
}

void setKernel5x5From3x3(Conv2dLayer& layer, int32_t oc, int32_t ic, const float k3[9]) {
    const size_t base =
        (static_cast<size_t>(oc) * static_cast<size_t>(layer.inChannels) +
         static_cast<size_t>(ic)) *
        25u;
    for (int32_t r = 0; r < 3; ++r) {
        for (int32_t c = 0; c < 3; ++c) {
            layer.weights[base + static_cast<size_t>((r + 1) * 5 + (c + 1))] = k3[r * 3 + c];
        }
    }
}

// Synthetic test image with crisp diagonal/vertical edges and smooth gradient regions for
// deterministic benchmarking and numerical edge-contrast validation.
void generateSyntheticTestRgbaFloat(int32_t w, int32_t h, std::vector<float>& outRgba) {
    outRgba.resize(static_cast<size_t>(w) * static_cast<size_t>(h) * 4u);
    for (int32_t y = 0; y < h; ++y) {
        for (int32_t x = 0; x < w; ++x) {
            const float fx = static_cast<float>(x) / static_cast<float>(std::max(1, w - 1));
            const float fy = static_cast<float>(y) / static_cast<float>(std::max(1, h - 1));
            const bool checker = ((x / 4) + (y / 4)) % 2 == 0;
            const bool insideBox = (x >= w / 4 && x < (3 * w) / 4 && y >= h / 4 && y < (3 * h) / 4);
            const float r = insideBox ? (checker ? 0.85f : 0.22f) : (0.15f + 0.50f * fx);
            const float g = insideBox ? (checker ? 0.82f : 0.28f) : (0.20f + 0.45f * fy);
            const float b = insideBox ? (checker ? 0.78f : 0.35f) : (0.30f + 0.35f * (1.0f - fx));
            const size_t idx = (static_cast<size_t>(y) * static_cast<size_t>(w) +
                                static_cast<size_t>(x)) *
                               4u;
            outRgba[idx + 0] = r;
            outRgba[idx + 1] = g;
            outRgba[idx + 2] = b;
            outRgba[idx + 3] = 1.0f;
        }
    }
}

float computeMeanEdgeMagnitude(const float* rgba, int32_t w, int32_t h) {
    if (w < 3 || h < 3) {
        return 0.0f;
    }
    double sum = 0.0;
    int64_t count = 0;
    auto lumaAt = [rgba, w](int32_t x, int32_t y) {
        const size_t idx = (static_cast<size_t>(y) * static_cast<size_t>(w) +
                            static_cast<size_t>(x)) *
                           4u;
        return 0.2126f * rgba[idx] + 0.7152f * rgba[idx + 1] + 0.0722f * rgba[idx + 2];
    };
    for (int32_t y = 1; y < h - 1; ++y) {
        for (int32_t x = 1; x < w - 1; ++x) {
            const float gx = lumaAt(x + 1, y) - lumaAt(x - 1, y);
            const float gy = lumaAt(x, y + 1) - lumaAt(x, y - 1);
            sum += static_cast<double>(std::sqrt(gx * gx + gy * gy));
            ++count;
        }
    }
    return count > 0 ? static_cast<float>(sum / static_cast<double>(count)) : 0.0f;
}

}  // namespace

#ifdef SMOOTHNYA_WITH_NCNN
struct NcnnNeuralUpscaler::NcnnImpl {
    ncnn::Net net;
    bool loaded = false;
    bool vulkanReady = false;
    std::string inputBlobName = "in0";
    std::string outputBlobName = "out0";
};
#endif

NeuralSrTopology sanitizeNeuralTopology(int32_t rawId) {
    switch (rawId) {
        case 0:
            return NeuralSrTopology::kFsrcnn2x;
        case 1:
            return NeuralSrTopology::kEspcn2x;
        case 2:
            return NeuralSrTopology::kFsrcnnx2x;
        default:
            return NeuralSrTopology::kFsrcnn2x;
    }
}

const char* neuralTopologyName(NeuralSrTopology topology) {
    switch (topology) {
        case NeuralSrTopology::kFsrcnn2x:
            return "FSRCNN-2x";
        case NeuralSrTopology::kEspcn2x:
            return "ESPCN-2x";
        case NeuralSrTopology::kFsrcnnx2x:
            return "FSRCNNX-2x";
    }
    return "FSRCNN-2x";
}

bool isNcnnCompiledIn() {
#ifdef SMOOTHNYA_WITH_NCNN
    return true;
#else
    return false;
#endif
}

bool evaluateNeuralBenchmarkGate(double measuredMs, double targetBudgetMs,
                                 bool validOutput, int32_t nanInfCount) {
    if (!validOutput || nanInfCount > 0) {
        return false;
    }
    if (!std::isfinite(measuredMs) || !std::isfinite(targetBudgetMs)) {
        return false;
    }
    if (measuredMs <= 0.0 || targetBudgetMs <= 0.0) {
        return false;
    }
    return measuredMs <= targetBudgetMs;
}

NcnnNeuralUpscaler::NcnnNeuralUpscaler() = default;

NcnnNeuralUpscaler::~NcnnNeuralUpscaler() {
    release();
}

bool NcnnNeuralUpscaler::init(const NeuralSrConfig& config) {
    release();
    config_ = config;
    if (!std::isfinite(config_.targetFrameBudgetMs) || config_.targetFrameBudgetMs <= 0.0) {
        config_.targetFrameBudgetMs = 8.0;
    }
    config_.numThreads = std::max(1, std::min(8, config_.numThreads));

    if (!buildDeterministicEdgeWeights(config_.topology)) {
        lastError_ = "Failed to initialize deterministic neural SR weights";
        return false;
    }

#ifdef SMOOTHNYA_WITH_NCNN
    ncnnImpl_ = new NcnnImpl();
    ncnnImpl_->net.opt.lightmode = true;
    ncnnImpl_->net.opt.num_threads = config_.numThreads;
    ncnnImpl_->net.opt.use_packing_layout = true;
    ncnnImpl_->net.opt.use_fp16_packed = config_.useFp16Packed;
    ncnnImpl_->net.opt.use_fp16_storage = config_.useFp16Storage;
    ncnnImpl_->net.opt.use_fp16_arithmetic = config_.useFp16Arithmetic;
    ncnnImpl_->net.opt.use_vulkan_compute = false;
    if (config_.useVulkanCompute && ncnn::get_gpu_count() > 0) {
        ncnnImpl_->net.opt.use_vulkan_compute = true;
        ncnnImpl_->vulkanReady = true;
    }
#endif

    initialized_ = true;
    benchmarkGatePassed_ = !config_.enforceBenchmarkGate;
    usingNcnnVulkan_ = false;
    customWeightsLoaded_ = false;
    lastError_.clear();
    return true;
}

bool NcnnNeuralUpscaler::loadWeightsFromFiles(const std::string& weightsPath,
                                              const std::string& paramPath) {
    if (!initialized_) {
        lastError_ = "Neural upscaler is not initialized";
        return false;
    }
    if (weightsPath.empty()) {
        lastError_ = "Weights file path is empty";
        return false;
    }

    // Check if an upstream Tencent ncnn (.param + .bin) pair was supplied.
    if (!paramPath.empty()) {
#ifdef SMOOTHNYA_WITH_NCNN
        if (ncnnImpl_ == nullptr) {
            lastError_ = "NCNN runtime handle unavailable";
            return false;
        }
        ncnnImpl_->net.clear();
        ncnnImpl_->net.opt.lightmode = true;
        ncnnImpl_->net.opt.num_threads = config_.numThreads;
        ncnnImpl_->net.opt.use_packing_layout = true;
        ncnnImpl_->net.opt.use_fp16_packed = config_.useFp16Packed;
        ncnnImpl_->net.opt.use_fp16_storage = config_.useFp16Storage;
        ncnnImpl_->net.opt.use_fp16_arithmetic = config_.useFp16Arithmetic;
        ncnnImpl_->net.opt.use_vulkan_compute = config_.useVulkanCompute && ncnnImpl_->vulkanReady;

        if (ncnnImpl_->net.load_param(paramPath.c_str()) != 0 ||
            ncnnImpl_->net.load_model(weightsPath.c_str()) != 0) {
            ncnnImpl_->loaded = false;
            usingNcnnVulkan_ = false;
            lastError_ = "ncnn::Net failed to load .param/.bin model files";
            return false;
        }
        ncnnImpl_->loaded = true;
        usingNcnnVulkan_ = ncnnImpl_->net.opt.use_vulkan_compute;
        customWeightsLoaded_ = true;
        if (config_.enforceBenchmarkGate) {
            benchmarkGatePassed_ = false;  // Must re-pass benchmark gate after loading new model!
        }
        lastError_.clear();
        return true;
#else
        lastError_ =
            "NCNN .param/.bin model requires building with -DSMOOTHNYA_NCNN_DIR=<path> "
            "(SMOOTHNYA_WITH_NCNN=1); built-in C++17 runtime accepts .snn weights";
        return false;
#endif
    }

    // Load SmoothNya .snn weights file into built-in C++17 runtime.
    if (!loadSnnWeightsFile(weightsPath)) {
        return false;
    }
    customWeightsLoaded_ = true;
    if (config_.enforceBenchmarkGate) {
        benchmarkGatePassed_ = false;  // Require fresh benchmark verification on custom weights.
    }
    return true;
}

bool NcnnNeuralUpscaler::loadSnnWeightsFile(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in.is_open()) {
        lastError_ = "Unable to open .snn weights file: " + path;
        return false;
    }

    uint32_t magic = 0;
    uint32_t version = 0;
    int32_t topologyId = 0;
    uint32_t layerCount = 0;
    in.read(reinterpret_cast<char*>(&magic), sizeof(magic));
    in.read(reinterpret_cast<char*>(&version), sizeof(version));
    in.read(reinterpret_cast<char*>(&topologyId), sizeof(topologyId));
    in.read(reinterpret_cast<char*>(&layerCount), sizeof(layerCount));

    if (!in.good() || magic != kSnnMagic || version != kSnnVersion ||
        layerCount == 0u || layerCount > 16u) {
        lastError_ = "Invalid .snn weights header";
        return false;
    }

    std::vector<Conv2dLayer> parsed;
    parsed.reserve(layerCount);
    for (uint32_t i = 0; i < layerCount; ++i) {
        Conv2dLayer layer{};
        int32_t flags = 0;
        in.read(reinterpret_cast<char*>(&layer.inChannels), sizeof(int32_t));
        in.read(reinterpret_cast<char*>(&layer.outChannels), sizeof(int32_t));
        in.read(reinterpret_cast<char*>(&layer.kernelSize), sizeof(int32_t));
        in.read(reinterpret_cast<char*>(&flags), sizeof(int32_t));
        if (!in.good()) {
            lastError_ = "Truncated .snn layer header";
            return false;
        }
        layer.hasPrelu = (flags & 1) != 0;
        layer.residualAddInput = (flags & 2) != 0;

        if (layer.inChannels <= 0 || layer.inChannels > 64 ||
            layer.outChannels <= 0 || layer.outChannels > 64 ||
            (layer.kernelSize != 1 && layer.kernelSize != 3 && layer.kernelSize != 5)) {
            lastError_ = "Unsupported .snn layer dimensions";
            return false;
        }

        const size_t weightCount = static_cast<size_t>(layer.outChannels) *
                                   static_cast<size_t>(layer.inChannels) *
                                   static_cast<size_t>(layer.kernelSize) *
                                   static_cast<size_t>(layer.kernelSize);
        layer.weights.resize(weightCount);
        layer.bias.resize(static_cast<size_t>(layer.outChannels));
        in.read(reinterpret_cast<char*>(layer.weights.data()),
                static_cast<std::streamsize>(weightCount * sizeof(float)));
        in.read(reinterpret_cast<char*>(layer.bias.data()),
                static_cast<std::streamsize>(static_cast<size_t>(layer.outChannels) * sizeof(float)));
        if (layer.hasPrelu) {
            layer.preluAlpha.resize(static_cast<size_t>(layer.outChannels));
            in.read(reinterpret_cast<char*>(layer.preluAlpha.data()),
                    static_cast<std::streamsize>(
                        static_cast<size_t>(layer.outChannels) * sizeof(float)));
        }
        if (!in.good()) {
            lastError_ = "Truncated .snn layer payload";
            return false;
        }
        parsed.push_back(std::move(layer));
    }

    if (!validateLayers(parsed)) {
        lastError_ = "Loaded .snn network topology failed channel/sub-pixel validation";
        return false;
    }

    config_.topology = sanitizeNeuralTopology(topologyId);
    layers_ = std::move(parsed);
    lastError_.clear();
    return true;
}

bool NcnnNeuralUpscaler::validateLayers(const std::vector<Conv2dLayer>& layers) const {
    if (layers.empty()) {
        return false;
    }
    if (layers.front().inChannels != 1 || layers.back().outChannels != 4) {
        return false;  // Must consume single-channel Y and emit 4 channels for 2x PixelShuffle.
    }
    for (size_t i = 0; i < layers.size(); ++i) {
        const Conv2dLayer& l = layers[i];
        if (i > 0 && l.inChannels != layers[i - 1].outChannels) {
            return false;
        }
        const size_t expectedW = static_cast<size_t>(l.outChannels) *
                                 static_cast<size_t>(l.inChannels) *
                                 static_cast<size_t>(l.kernelSize) *
                                 static_cast<size_t>(l.kernelSize);
        if (l.weights.size() != expectedW ||
            l.bias.size() != static_cast<size_t>(l.outChannels)) {
            return false;
        }
        for (float v : l.weights) {
            if (!std::isfinite(v)) {
                return false;
            }
        }
        for (float v : l.bias) {
            if (!std::isfinite(v)) {
                return false;
            }
        }
    }
    return true;
}

bool NcnnNeuralUpscaler::buildDeterministicEdgeWeights(NeuralSrTopology topology) {
    layers_.clear();

    // Directional Sobel / Laplacian zero-mean kernels preserve flat regions exactly (output 0)
    // and extract crisp horizontal, vertical, diagonal, and isotropic edge energy for real
    // sub-pixel high-frequency residual reconstruction.
    constexpr float kSobelX[9] = {
        -0.25f, 0.0f, 0.25f,
        -0.50f, 0.0f, 0.50f,
        -0.25f, 0.0f, 0.25f,
    };
    constexpr float kSobelY[9] = {
        -0.25f, -0.50f, -0.25f,
         0.00f,  0.00f,  0.00f,
         0.25f,  0.50f,  0.25f,
    };
    constexpr float kLaplacian[9] = {
         0.00f, -0.25f,  0.00f,
        -0.25f,  1.00f, -0.25f,
         0.00f, -0.25f,  0.00f,
    };
    constexpr float kDiag1[9] = {
         0.00f,  0.25f,  0.50f,
        -0.25f,  0.00f,  0.25f,
        -0.50f, -0.25f,  0.00f,
    };
    constexpr float kDiag2[9] = {
         0.50f,  0.25f,  0.00f,
         0.25f,  0.00f, -0.25f,
         0.00f, -0.25f, -0.50f,
    };
    constexpr float kCenterPass[9] = {
        0.0f, 0.0f, 0.0f,
        0.0f, 1.0f, 0.0f,
        0.0f, 0.0f, 0.0f,
    };

    if (topology == NeuralSrTopology::kEspcn2x) {
        // ESPCN-2x: Conv1(5x5, 1->6, PReLU) -> Conv2(3x3, 6->4, PReLU) -> Conv3(3x3, 4->4 PixelShuffle)
        Conv2dLayer c1{};
        c1.inChannels = 1;
        c1.outChannels = 6;
        c1.kernelSize = 5;
        c1.hasPrelu = true;
        c1.weights.assign(6u * 1u * 25u, 0.0f);
        c1.bias.assign(6u, 0.0f);
        c1.preluAlpha.assign(6u, 0.25f);
        setKernel5x5From3x3(c1, 0, 0, kLaplacian);
        setKernel5x5From3x3(c1, 1, 0, kSobelX);
        setKernel5x5From3x3(c1, 2, 0, kSobelY);
        setKernel5x5From3x3(c1, 3, 0, kDiag1);
        setKernel5x5From3x3(c1, 4, 0, kDiag2);
        // Channel 5: inverted Laplacian for negative dark-edge valley preservation
        float kNegLap[9];
        for (int i = 0; i < 9; ++i) {
            kNegLap[i] = -kLaplacian[i];
        }
        setKernel5x5From3x3(c1, 5, 0, kNegLap);

        Conv2dLayer c2{};
        c2.inChannels = 6;
        c2.outChannels = 4;
        c2.kernelSize = 3;
        c2.hasPrelu = true;
        c2.weights.assign(4u * 6u * 9u, 0.0f);
        c2.bias.assign(4u, 0.0f);
        c2.preluAlpha.assign(4u, 0.2f);
        for (int32_t oc = 0; oc < 4; ++oc) {
            setKernel3x3(c2, oc, 0, kCenterPass);
            // Slight negative lobe subtraction for dark-edge preservation
            float negHalf[9] = {0, 0, 0, 0, -0.85f, 0, 0, 0, 0};
            setKernel3x3(c2, oc, 5, negHalf);
            const float sxSign = (oc == 1 || oc == 3) ? 0.15f : -0.15f;
            const float sySign = (oc == 2 || oc == 3) ? 0.15f : -0.15f;
            float gxW[9] = {0, 0, 0, 0, sxSign, 0, 0, 0, 0};
            float gyW[9] = {0, 0, 0, 0, sySign, 0, 0, 0, 0};
            setKernel3x3(c2, oc, 1, gxW);
            setKernel3x3(c2, oc, 2, gyW);
        }

        Conv2dLayer c3{};
        c3.inChannels = 4;
        c3.outChannels = 4;
        c3.kernelSize = 3;
        c3.hasPrelu = false;
        c3.weights.assign(4u * 4u * 9u, 0.0f);
        c3.bias.assign(4u, 0.0f);
        for (int32_t oc = 0; oc < 4; ++oc) {
            setKernel3x3(c3, oc, oc, kCenterPass);
        }

        layers_.push_back(std::move(c1));
        layers_.push_back(std::move(c2));
        layers_.push_back(std::move(c3));
        residualGain_ = 0.24f;
        return validateLayers(layers_);
    }

    // FSRCNN-2x & FSRCNNX-2x:
    // Feature Extraction (5x5, 1->8) -> Shrinking (1x1, 8->4) ->
    // Mapping (2x [3x3, 4->4] for FSRCNN; 3x residual [3x3, 4->4] for FSRCNNX) ->
    // Expanding (1x1, 4->8) -> Sub-pixel Conv (3x3, 8->4 + PixelShuffle 2x)
    Conv2dLayer feat{};
    feat.inChannels = 1;
    feat.outChannels = 8;
    feat.kernelSize = 5;
    feat.hasPrelu = true;
    feat.weights.assign(8u * 1u * 25u, 0.0f);
    feat.bias.assign(8u, 0.0f);
    feat.preluAlpha.assign(8u, 0.25f);
    setKernel5x5From3x3(feat, 0, 0, kLaplacian);
    setKernel5x5From3x3(feat, 1, 0, kSobelX);
    setKernel5x5From3x3(feat, 2, 0, kSobelY);
    setKernel5x5From3x3(feat, 3, 0, kDiag1);
    setKernel5x5From3x3(feat, 4, 0, kDiag2);
    float kNegLap[9];
    float kNegSx[9];
    float kNegSy[9];
    for (int i = 0; i < 9; ++i) {
        kNegLap[i] = -kLaplacian[i];
        kNegSx[i] = -kSobelX[i];
        kNegSy[i] = -kSobelY[i];
    }
    setKernel5x5From3x3(feat, 5, 0, kNegLap);
    setKernel5x5From3x3(feat, 6, 0, kNegSx);
    setKernel5x5From3x3(feat, 7, 0, kNegSy);

    Conv2dLayer shrink{};
    shrink.inChannels = 8;
    shrink.outChannels = 4;
    shrink.kernelSize = 1;
    shrink.hasPrelu = true;
    shrink.weights.assign(4u * 8u, 0.0f);
    shrink.bias.assign(4u, 0.0f);
    shrink.preluAlpha.assign(4u, 0.25f);
    // Combine positive/negative pairs cleanly into 4 compact edge channels
    shrink.weights[0 * 8 + 0] = 0.85f;
    shrink.weights[0 * 8 + 5] = -0.85f;
    shrink.weights[1 * 8 + 1] = 0.65f;
    shrink.weights[1 * 8 + 6] = -0.65f;
    shrink.weights[2 * 8 + 2] = 0.65f;
    shrink.weights[2 * 8 + 7] = -0.65f;
    shrink.weights[3 * 8 + 3] = 0.45f;
    shrink.weights[3 * 8 + 4] = 0.45f;

    layers_.push_back(std::move(feat));
    layers_.push_back(std::move(shrink));

    const bool isFsrcnnx = (topology == NeuralSrTopology::kFsrcnnx2x);
    const int32_t mappingLayers = isFsrcnnx ? 3 : 2;
    for (int32_t m = 0; m < mappingLayers; ++m) {
        Conv2dLayer map{};
        map.inChannels = 4;
        map.outChannels = 4;
        map.kernelSize = 3;
        map.hasPrelu = true;
        map.residualAddInput = isFsrcnnx;
        map.weights.assign(4u * 4u * 9u, 0.0f);
        map.bias.assign(4u, 0.0f);
        map.preluAlpha.assign(4u, 0.20f);

        const float smooth3x3[9] = {
            0.03f, 0.07f, 0.03f,
            0.07f, isFsrcnnx ? 0.18f : 0.60f, 0.07f,
            0.03f, 0.07f, 0.03f,
        };
        for (int32_t c = 0; c < 4; ++c) {
            setKernel3x3(map, c, c, smooth3x3);
        }
        layers_.push_back(std::move(map));
    }

    Conv2dLayer expand{};
    expand.inChannels = 4;
    expand.outChannels = 8;
    expand.kernelSize = 1;
    expand.hasPrelu = true;
    expand.weights.assign(8u * 4u, 0.0f);
    expand.bias.assign(8u, 0.0f);
    expand.preluAlpha.assign(8u, 0.25f);
    for (int32_t c = 0; c < 4; ++c) {
        expand.weights[static_cast<size_t>(c) * 4u + static_cast<size_t>(c)] = 1.0f;
        expand.weights[static_cast<size_t>(c + 4) * 4u + static_cast<size_t>(c)] = 0.35f;
    }

    Conv2dLayer subpixel{};
    subpixel.inChannels = 8;
    subpixel.outChannels = 4;
    subpixel.kernelSize = 3;
    subpixel.hasPrelu = false;
    subpixel.weights.assign(4u * 8u * 9u, 0.0f);
    subpixel.bias.assign(4u, 0.0f);
    for (int32_t q = 0; q < 4; ++q) {
        setKernel3x3(subpixel, q, 0, kCenterPass);
        const float dxSign = (q == 1 || q == 3) ? 0.18f : -0.18f;
        const float dySign = (q == 2 || q == 3) ? 0.18f : -0.18f;
        float gxKernel[9] = {0, 0, 0, 0, dxSign, 0, 0, 0, 0};
        float gyKernel[9] = {0, 0, 0, 0, dySign, 0, 0, 0, 0};
        setKernel3x3(subpixel, q, 1, gxKernel);
        setKernel3x3(subpixel, q, 2, gyKernel);
    }

    layers_.push_back(std::move(expand));
    layers_.push_back(std::move(subpixel));
    residualGain_ = isFsrcnnx ? 0.20f : 0.24f;
    return validateLayers(layers_);
}

bool NcnnNeuralUpscaler::runBuiltinCpuNetwork2x(const std::vector<float>& srcY,
                                                int32_t srcW, int32_t srcH,
                                                std::vector<float>& outY2x) const {
    if (layers_.empty()) {
        return false;
    }

    const bool simulateFp16 = config_.useFp16Arithmetic || config_.useFp16Storage;
    std::vector<float> cur = srcY;
    int32_t curC = 1;
    std::vector<float> next;

    for (const Conv2dLayer& layer : layers_) {
        conv2dForward(cur, curC, srcH, srcW, layer, simulateFp16, next);
        cur.swap(next);
        curC = layer.outChannels;
    }

    if (curC != 4) {
        return false;
    }

    std::vector<float> residual2x;
    pixelShuffle2x(cur, srcW, srcH, residual2x);

    std::vector<float> baseY2x;
    bicubicUpscalePlane2x(srcY, srcW, srcH, baseY2x);

    const size_t dstCount = baseY2x.size();
    outY2x.resize(dstCount);
    for (size_t i = 0; i < dstCount; ++i) {
        const float r = std::max(-0.35f, std::min(0.35f, residual2x[i] * residualGain_));
        outY2x[i] = clamp01(baseY2x[i] + r);
    }
    return true;
}

bool NcnnNeuralUpscaler::runLumaNetwork2x(const std::vector<float>& srcY,
                                          int32_t srcW, int32_t srcH,
                                          std::vector<float>& outY2x) {
#ifdef SMOOTHNYA_WITH_NCNN
    if (ncnnImpl_ != nullptr && ncnnImpl_->loaded) {
        ncnn::Mat inMat(srcW, srcH, 1);
        std::memcpy(inMat.data, srcY.data(),
                    static_cast<size_t>(srcW) * static_cast<size_t>(srcH) * sizeof(float));

        ncnn::Extractor ex = ncnnImpl_->net.create_extractor();
        ex.input(ncnnImpl_->inputBlobName.c_str(), inMat);
        ncnn::Mat outMat;
        if (ex.extract(ncnnImpl_->outputBlobName.c_str(), outMat) == 0 &&
            outMat.w == srcW * 2 && outMat.h == srcH * 2 && outMat.c >= 1) {
            const size_t dstCount = static_cast<size_t>(srcW * 2) * static_cast<size_t>(srcH * 2);
            outY2x.resize(dstCount);
            const float* outPtr = outMat.channel(0);
            for (size_t i = 0; i < dstCount; ++i) {
                outY2x[i] = clamp01(outPtr[i]);
            }
            return true;
        }
        // If external ncnn extraction fails, fall back cleanly to built-in C++17 runtime.
        usingNcnnVulkan_ = false;
    }
#endif
    return runBuiltinCpuNetwork2x(srcY, srcW, srcH, outY2x);
}

NeuralBenchmarkResult NcnnNeuralUpscaler::benchmarkModelMs(int32_t srcW, int32_t srcH,
                                                           double targetBudgetMs,
                                                           int32_t warmupRuns,
                                                           int32_t measureRuns) {
    NeuralBenchmarkResult res{};
    res.ncnnLinked = isNcnnCompiledIn();
    res.usesNcnnVulkan = usingNcnnVulkan_;
    res.topology = config_.topology;
    res.backendName = getBackendName();
    res.targetBudgetMs = (std::isfinite(targetBudgetMs) && targetBudgetMs > 0.0)
                             ? targetBudgetMs
                             : config_.targetFrameBudgetMs;

    if (!initialized_) {
        res.validOutput = false;
        res.gatePassed = false;
        res.reason = "neural_upscaler_not_initialized";
        lastBenchmark_ = res;
        benchmarkGatePassed_ = false;
        return res;
    }

    const int32_t clampedW = std::max(kMinDim, std::min(kMaxDim / 2, srcW));
    const int32_t clampedH = std::max(kMinDim, std::min(kMaxDim / 2, srcH));
    const int32_t dstW = clampedW * 2;
    const int32_t dstH = clampedH * 2;
    res.srcWidth = clampedW;
    res.srcHeight = clampedH;
    res.dstWidth = dstW;
    res.dstHeight = dstH;

    const int32_t safeWarmup = std::max(0, std::min(5, warmupRuns));
    const int32_t safeRuns = std::max(1, std::min(15, measureRuns));

    std::vector<float> srcRgba;
    generateSyntheticTestRgbaFloat(clampedW, clampedH, srcRgba);
    std::vector<float> dstRgba(static_cast<size_t>(dstW) * static_cast<size_t>(dstH) * 4u, 0.0f);

    // Temporarily bypass gate during benchmark measurement itself.
    const bool prevGate = benchmarkGatePassed_;
    const bool prevEnforce = config_.enforceBenchmarkGate;
    config_.enforceBenchmarkGate = false;

    bool allOk = true;
    for (int32_t w = 0; w < safeWarmup; ++w) {
        if (!upscaleRgbaFloat(srcRgba.data(), clampedW, clampedH, dstRgba.data(), dstW, dstH)) {
            allOk = false;
            break;
        }
    }

    double sumMs = 0.0;
    double minMs = std::numeric_limits<double>::max();
    double maxMs = 0.0;
    if (allOk) {
        for (int32_t r = 0; r < safeRuns; ++r) {
            const auto t0 = std::chrono::steady_clock::now();
            const bool ok =
                upscaleRgbaFloat(srcRgba.data(), clampedW, clampedH, dstRgba.data(), dstW, dstH);
            const auto t1 = std::chrono::steady_clock::now();
            if (!ok) {
                allOk = false;
                break;
            }
            const double ms =
                std::chrono::duration<double, std::milli>(t1 - t0).count();
            sumMs += ms;
            minMs = std::min(minMs, ms);
            maxMs = std::max(maxMs, ms);
        }
    }

    config_.enforceBenchmarkGate = prevEnforce;

    if (!allOk) {
        res.validOutput = false;
        res.gatePassed = false;
        res.reason = "neural_benchmark_execution_failed: " + lastError_;
        benchmarkGatePassed_ = false;
        lastBenchmark_ = res;
        return res;
    }

    int32_t nanInf = 0;
    float minCh = 1.0f;
    float maxCh = 0.0f;
    for (float v : dstRgba) {
        if (!std::isfinite(v)) {
            ++nanInf;
        } else {
            minCh = std::min(minCh, v);
            maxCh = std::max(maxCh, v);
        }
    }

    const float srcEdge = computeMeanEdgeMagnitude(srcRgba.data(), clampedW, clampedH);
    const float dstEdge = computeMeanEdgeMagnitude(dstRgba.data(), dstW, dstH);

    res.measuredMs = std::max(1e-4, sumMs / static_cast<double>(safeRuns));
    res.minMs = (minMs == std::numeric_limits<double>::max()) ? 0.0 : minMs;
    res.maxMs = maxMs;
    res.nanInfCount = nanInf;
    res.minChannel = minCh;
    res.maxChannel = maxCh;
    res.edgeContrastGain = (srcEdge > 1e-5f) ? (dstEdge / srcEdge) : 1.0f;
    res.validOutput = (nanInf == 0) && (maxCh > minCh);
    res.gatePassed = evaluateNeuralBenchmarkGate(res.measuredMs, res.targetBudgetMs,
                                                 res.validOutput, res.nanInfCount);
    if (res.gatePassed) {
        res.reason = "benchmark_gate_passed";
        benchmarkGatePassed_ = true;
    } else {
        res.reason = res.validOutput ? "benchmark_exceeded_target_budget"
                                     : "benchmark_invalid_output";
        benchmarkGatePassed_ = false;
        lastError_ = res.reason;
    }

    // If gate enforcement is disabled explicitly, preserve previous allowed state only if valid.
    if (!config_.enforceBenchmarkGate && res.validOutput && prevGate) {
        benchmarkGatePassed_ = true;
    }

    lastBenchmark_ = res;
    return res;
}

bool NcnnNeuralUpscaler::upscaleRgbaFloat(const float* srcRgba, int32_t srcW, int32_t srcH,
                                          float* dstRgba, int32_t dstW, int32_t dstH) {
    if (!initialized_) {
        lastError_ = "Neural upscaler not initialized";
        return false;
    }
    if (config_.enforceBenchmarkGate && !benchmarkGatePassed_) {
        lastError_ = "Neural SR refused: strict benchmark gate not passed";
        return false;
    }
    if (srcRgba == nullptr || dstRgba == nullptr ||
        srcW < kMinDim || srcH < kMinDim ||
        srcW > kMaxDim / 2 || srcH > kMaxDim / 2 ||
        dstW != srcW * 2 || dstH != srcH * 2) {
        lastError_ = "Invalid dimensions or null buffers (requires exact 2x output)";
        return false;
    }

    std::vector<float> yIn;
    std::vector<float> cbIn;
    std::vector<float> crIn;
    rgbToYCbCrPlanes(srcRgba, srcW, srcH, yIn, cbIn, crIn);

    std::vector<float> yOut2x;
    if (!runLumaNetwork2x(yIn, srcW, srcH, yOut2x)) {
        lastError_ = "Neural luma inference failed";
        return false;
    }

    std::vector<float> cbOut2x;
    std::vector<float> crOut2x;
    bicubicUpscalePlane2x(cbIn, srcW, srcH, cbOut2x);
    bicubicUpscalePlane2x(crIn, srcW, srcH, crOut2x);

    yCbCrPlanesToRgbaFloat(yOut2x, cbOut2x, crOut2x, dstW, dstH, dstRgba);
    return true;
}

bool NcnnNeuralUpscaler::upscaleRgba8(const uint8_t* srcRgba, int32_t srcW, int32_t srcH,
                                      uint8_t* dstRgba, int32_t dstW, int32_t dstH) {
    if (srcRgba == nullptr || dstRgba == nullptr ||
        srcW < kMinDim || srcH < kMinDim ||
        srcW > kMaxDim / 2 || srcH > kMaxDim / 2 ||
        dstW != srcW * 2 || dstH != srcH * 2) {
        lastError_ = "Invalid RGBA8 buffers or non-2x dimensions";
        return false;
    }

    const size_t srcPixels = static_cast<size_t>(srcW) * static_cast<size_t>(srcH);
    const size_t dstPixels = static_cast<size_t>(dstW) * static_cast<size_t>(dstH);
    std::vector<float> srcFloat(srcPixels * 4u);
    std::vector<float> dstFloat(dstPixels * 4u);

    constexpr float kInv255 = 1.0f / 255.0f;
    for (size_t i = 0; i < srcPixels * 4u; ++i) {
        srcFloat[i] = static_cast<float>(srcRgba[i]) * kInv255;
    }

    if (!upscaleRgbaFloat(srcFloat.data(), srcW, srcH, dstFloat.data(), dstW, dstH)) {
        return false;
    }

    for (size_t i = 0; i < dstPixels * 4u; ++i) {
        const float scaled = clamp01(dstFloat[i]) * 255.0f + 0.5f;
        dstRgba[i] = static_cast<uint8_t>(std::max(0.0f, std::min(255.0f, scaled)));
    }
    return true;
}

std::string NcnnNeuralUpscaler::getBackendName() const {
    if (usingNcnnVulkan_) {
        return std::string("ncnn-vulkan-fp16:") + neuralTopologyName(config_.topology);
    }
    if (isNcnnCompiledIn()) {
        return std::string("ncnn-cpu-fallback:") + neuralTopologyName(config_.topology);
    }
    const char* prec = (config_.useFp16Arithmetic || config_.useFp16Storage) ? "fp16" : "fp32";
    return std::string("smoothnya-cpp17-") + prec + ":" + neuralTopologyName(config_.topology);
}

void NcnnNeuralUpscaler::release() {
#ifdef SMOOTHNYA_WITH_NCNN
    if (ncnnImpl_ != nullptr) {
        ncnnImpl_->net.clear();
        delete ncnnImpl_;
        ncnnImpl_ = nullptr;
    }
#endif
    layers_.clear();
    initialized_ = false;
    benchmarkGatePassed_ = false;
    usingNcnnVulkan_ = false;
    customWeightsLoaded_ = false;
}

}  // namespace smoothnya::gfx
