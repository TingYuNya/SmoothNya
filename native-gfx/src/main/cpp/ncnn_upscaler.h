#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace smoothnya::gfx {

// Clean-room, BSD-3-Clause / GPL-3.0 compatible lightweight mobile neural SR topologies.
// All topologies perform 2x sub-pixel (PixelShuffle r=2) upscaling on luma Y with
// Catmull-Rom bicubic 2x reconstruction on chroma Cb/Cr.
enum class NeuralSrTopology : int32_t {
    kFsrcnn2x = 0,
    kEspcn2x = 1,
    kFsrcnnx2x = 2,
};

struct NeuralSrConfig {
    NeuralSrTopology topology = NeuralSrTopology::kFsrcnn2x;
    bool useVulkanCompute = true;
    bool useFp16Packed = true;
    bool useFp16Storage = true;
    bool useFp16Arithmetic = true;
    bool enforceBenchmarkGate = true;
    double targetFrameBudgetMs = 8.0;
    int32_t numThreads = 2;
};

struct NeuralBenchmarkResult {
    bool validOutput = false;
    bool gatePassed = false;
    bool ncnnLinked = false;
    bool usesNcnnVulkan = false;
    NeuralSrTopology topology = NeuralSrTopology::kFsrcnn2x;
    int32_t srcWidth = 0;
    int32_t srcHeight = 0;
    int32_t dstWidth = 0;
    int32_t dstHeight = 0;
    double measuredMs = 0.0;
    double minMs = 0.0;
    double maxMs = 0.0;
    double targetBudgetMs = 0.0;
    int32_t nanInfCount = 0;
    float minChannel = 0.0f;
    float maxChannel = 0.0f;
    float edgeContrastGain = 0.0f;
    std::string backendName;
    std::string reason;
};

// Convolution layer specification for the built-in self-contained C++17 neural runtime.
struct Conv2dLayer {
    int32_t inChannels = 0;
    int32_t outChannels = 0;
    int32_t kernelSize = 3;
    bool hasPrelu = false;
    bool residualAddInput = false;
    // Weights layout: [outC][inC][kH][kW]
    std::vector<float> weights;
    std::vector<float> bias;
    // Per-channel PReLU slope (size == outChannels when hasPrelu is true)
    std::vector<float> preluAlpha;
};

NeuralSrTopology sanitizeNeuralTopology(int32_t rawId);
const char* neuralTopologyName(NeuralSrTopology topology);
bool isNcnnCompiledIn();

// Strict benchmark gate predicate: refuses if timing is non-finite/non-positive,
// exceeds targetBudgetMs, output failed validation, or any NaN/Inf appeared.
bool evaluateNeuralBenchmarkGate(double measuredMs, double targetBudgetMs,
                                 bool validOutput, int32_t nanInfCount);

class NcnnNeuralUpscaler {
public:
    NcnnNeuralUpscaler();
    ~NcnnNeuralUpscaler();

    NcnnNeuralUpscaler(const NcnnNeuralUpscaler&) = delete;
    NcnnNeuralUpscaler& operator=(const NcnnNeuralUpscaler&) = delete;

    // Initializes the runtime and loads built-in deterministic edge-preserving weights.
    // When enforceBenchmarkGate is true, inference stays gated OFF until benchmarkModelMs()
    // succeeds within the target frame budget.
    bool init(const NeuralSrConfig& config);

    // Loads external neural weights:
    // - SmoothNya ".snn" binary weight file into the built-in C++17 runtime, OR
    // - Upstream Tencent ncnn ".param" + ".bin" pair when built with SMOOTHNYA_WITH_NCNN=1.
    bool loadWeightsFromFiles(const std::string& weightsPath, const std::string& paramPath = "");

    // Benchmarks real 2x inference latency on a synthetic edge test pattern and updates
    // the internal benchmark gate state. Refuses to enable the session if measuredMs exceeds
    // targetBudgetMs or output is numerically invalid.
    NeuralBenchmarkResult benchmarkModelMs(int32_t srcW, int32_t srcH,
                                           double targetBudgetMs,
                                           int32_t warmupRuns = 1,
                                           int32_t measureRuns = 3);

    // Executes 2x neural super-resolution on RGBA8 interleaved input -> 2x RGBA8 output.
    // Fails closed if not initialized or if enforceBenchmarkGate is enabled and the gate
    // has not been passed.
    bool upscaleRgba8(const uint8_t* srcRgba, int32_t srcW, int32_t srcH,
                      uint8_t* dstRgba, int32_t dstW, int32_t dstH);

    // Executes 2x neural super-resolution on RGBA float [0..1] interleaved buffers.
    bool upscaleRgbaFloat(const float* srcRgba, int32_t srcW, int32_t srcH,
                          float* dstRgba, int32_t dstW, int32_t dstH);

    bool isInitialized() const { return initialized_; }
    bool isBenchmarkGatePassed() const { return benchmarkGatePassed_; }
    bool isUsingNcnnVulkan() const { return usingNcnnVulkan_; }
    const NeuralSrConfig& getConfig() const { return config_; }
    const NeuralBenchmarkResult& getLastBenchmark() const { return lastBenchmark_; }
    const std::string& getLastError() const { return lastError_; }
    std::string getBackendName() const;

    void release();

private:
    bool buildDeterministicEdgeWeights(NeuralSrTopology topology);
    bool loadSnnWeightsFile(const std::string& path);
    bool runLumaNetwork2x(const std::vector<float>& srcY, int32_t srcW, int32_t srcH,
                          std::vector<float>& outY2x);
    bool runBuiltinCpuNetwork2x(const std::vector<float>& srcY, int32_t srcW, int32_t srcH,
                                std::vector<float>& outY2x) const;
    bool validateLayers(const std::vector<Conv2dLayer>& layers) const;

    NeuralSrConfig config_{};
    bool initialized_ = false;
    bool benchmarkGatePassed_ = false;
    bool usingNcnnVulkan_ = false;
    bool customWeightsLoaded_ = false;
    float residualGain_ = 0.22f;
    std::vector<Conv2dLayer> layers_;
    NeuralBenchmarkResult lastBenchmark_{};
    std::string lastError_;

#ifdef SMOOTHNYA_WITH_NCNN
    struct NcnnImpl;
    NcnnImpl* ncnnImpl_ = nullptr;
#endif
};

}  // namespace smoothnya::gfx
