#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace smoothnya::gfx {

struct FlowVec2 {
    float x = 0.0f;
    float y = 0.0f;
};

struct OpticalFlowConfig {
    int32_t width = 0;
    int32_t height = 0;
    int32_t blockSize = 4;                  // Clamped to [2..16]
    int32_t searchRadius = 4;               // Per-level search radius, clamped [1..16]
    float sceneCutThreshold = 0.35f;        // Histogram Bhattacharyya/L1 threshold [0.05..1.0]
    float duplicateDiffThreshold = 0.004f;  // Normalized mean luma diff [0..0.1]
    float occlusionThreshold = 1.5f;        // Forward-backward flow inconsistency in pixels
};

struct FrameSynthesisResult {
    bool ok = false;
    bool synthesized = false;
    bool sceneCutDetected = false;
    bool duplicateFrameDetected = false;
    // Strictly false: SmoothNya never passes off linear alpha-blending as optical-flow FG.
    bool isSimpleLinearBlend = false;
    float occlusionRatio = 0.0f;
    float histogramDistance = 0.0f;
    float l1HistogramDistance = 0.0f;
    float meanFrameDiff = 0.0f;
    float meanFlowMagnitude = 0.0f;
    double elapsedMs = 0.0;
    uint64_t prevSignature = 0;
    uint64_t currSignature = 0;
    std::string reason;
};

// Metadata + Mali subgroup-size-agnostic Vulkan/GLES compute shader descriptor
// explicitly avoiding AMD ffx_opticalflow's waveLaneCount == 32 bug on Mali subgroup-16 GPUs.
struct OpticalFlowGpuDescriptor {
    bool subgroupSizeAgnostic = true;
    bool maliWave16Safe = true;
    bool requiresVulkanMemoryModel = false;
    int32_t workgroupSizeX = 8;
    int32_t workgroupSizeY = 8;
    int32_t maxSubgroupsPerWorkgroup = 8;
    std::string entryPoint;
    std::string glsl450ComputeSource;
    std::string notes;
};

// Computes 8x8 quantized luma FNV-1a 64-bit frame signature for fast duplicate detection.
uint64_t computeLumaSignature8x8(const uint8_t* rgba, int32_t width, int32_t height);

// Computes normalized mean absolute luma difference in [0..1] between two RGBA8 frames.
float computeMeanLumaDiffRgba8(const uint8_t* prevRgba, const uint8_t* currRgba,
                               int32_t width, int32_t height);

// Computes 256-bin luma histogram Bhattacharyya & L1 distances in [0..1].
void computeLumaHistogramDistances(const float* lumaPrev, const float* lumaCurr,
                                   int32_t pixelCount,
                                   float& outBhattacharyya, float& outL1);

// Returns the Mali subgroup-16-safe compute shader descriptor for GPU optical-flow offload.
OpticalFlowGpuDescriptor getMaliSafeOpticalFlowShaderDescriptor();

class OpticalFlowFrameGenerator {
public:
    OpticalFlowFrameGenerator();
    ~OpticalFlowFrameGenerator();

    OpticalFlowFrameGenerator(const OpticalFlowFrameGenerator&) = delete;
    OpticalFlowFrameGenerator& operator=(const OpticalFlowFrameGenerator&) = delete;

    bool init(const OpticalFlowConfig& config);
    void resetTemporalState();
    void release();

    // Synthesizes a motion-compensated intermediate frame at normalized time alpha in [0.05..0.95]
    // (default 0.5f) between prevRgba and currRgba (both RGBA8, width*height*4 bytes).
    // On scene cut or duplicate frame, bypasses synthesis cleanly and copies currRgba to outRgba.
    FrameSynthesisResult synthesizeIntermediateFrame(const uint8_t* prevRgba,
                                                     const uint8_t* currRgba,
                                                     uint8_t* outRgba,
                                                     int32_t width,
                                                     int32_t height,
                                                     float alpha = 0.5f);

    bool isInitialized() const { return initialized_; }
    const OpticalFlowConfig& getConfig() const { return config_; }

private:
    struct LumaPyramid {
        static constexpr int32_t kLevels = 3;
        int32_t widths[kLevels] = {0, 0, 0};
        int32_t heights[kLevels] = {0, 0, 0};
        std::vector<float> levels[kLevels];
    };

    void buildGaussianLumaPyramid(const uint8_t* rgba, int32_t w, int32_t h,
                                  LumaPyramid& outPyramid) const;

    void estimateBidirectionalFlow(const LumaPyramid& pyrPrev,
                                   const LumaPyramid& pyrCurr,
                                   std::vector<FlowVec2>& flow01,
                                   std::vector<FlowVec2>& flow10) const;

    void estimateOneWayPyramidalFlow(const LumaPyramid& srcPyr,
                                     const LumaPyramid& dstPyr,
                                     std::vector<FlowVec2>& denseFlow) const;

    OpticalFlowConfig config_{};
    bool initialized_ = false;
    float emaMeanFrameDiff_ = -1.0f;
};

}  // namespace smoothnya::gfx
