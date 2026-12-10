#pragma once

#include <array>
#include <cstdint>

namespace smoothnya::gfx {

// MIT-clean algorithm identifiers shared across C++17 native pipelines and Java NativeSrConfig.
enum class SrAlgorithm : int32_t {
    kBilinear = 0,
    kBicubic = 1,
    kLanczos2 = 2,
    kCas = 3,
    kFsr1 = 4,
    kAnime4k = 5,
};

// Exact AMD FidelityFX FSR 1.0 RCAS negative lobe limit (MIT, GPUOpen-Effects/FidelityFX-FSR).
constexpr float kFsrRcasLimit = 0.25f - (1.0f / 16.0f);  // 0.1875f
constexpr float kFsrRcasMinStops = 0.0f;
constexpr float kFsrRcasMaxStops = 2.0f;

// Exact AMD FidelityFX CAS scaling area limit (MIT, ffx_cas.h).
constexpr float kCasAreaLimit = 4.0f;

struct Fsr1EasuConstants {
    std::array<float, 4> con0{};
    std::array<float, 4> con1{};
    std::array<float, 4> con2{};
    std::array<float, 4> con3{};
};

struct Fsr1RcasConstants {
    float clampedStops = 0.2f;
    float linearSharpness = 0.87055056f;
    float rcasLimit = kFsrRcasLimit;
    uint32_t con0Bits = 0;
    uint32_t con1Half2 = 0;
};

struct CasConstants {
    std::array<float, 4> const0{};
    std::array<float, 4> const1{};
    float clampedSharpness = 0.5f;
    float sharpnessPeak = -0.15384616f;  // -1 / lerp(8, 5, 0.5)
    float areaScaleRatio = 1.0f;
    uint32_t peakHalf2 = 0;
};

struct ReferenceBenchmarkResult {
    double elapsedMs = 0.0;
    bool validOutput = false;
    int32_t nanInfCount = 0;
    float minChannel = 0.0f;
    float maxChannel = 0.0f;
    float meanLuma = 0.0f;
    float edgeContrastDelta = 0.0f;
};

SrAlgorithm sanitizeAlgorithm(int32_t rawId);
const char* algorithmName(SrAlgorithm algo);

uint32_t floatToBits(float v);
uint16_t floatToHalfBits(float v);
uint32_t packHalf2x16(float x, float y);

// Exact MIT AMD FSR 1.0 EASU constant setup (FsrEasuCon).
Fsr1EasuConstants computeFsr1EasuConstants(float inViewportW, float inViewportH,
                                           float inTextureW, float inTextureH,
                                           float outSizeW, float outSizeH);

// Exact MIT AMD FSR 1.0 RCAS constant setup (FsrRcasCon).
Fsr1RcasConstants computeFsr1RcasConstants(float sharpnessStops);

// Maps normalized UI sharpness [0.0..1.0] (1.0 = sharpest) to FSR 1.0 RCAS stops [2.0..0.0].
float uiSharpnessToRcasStops(float uiSharpness);

// Exact MIT AMD FidelityFX CAS constant setup (CasSetup).
CasConstants computeCasConstants(float inW, float inH, float outW, float outH, float sharpness);

// Evaluates Catmull-Rom (a = -0.5) cubic kernel weight.
float catmullRomWeight(float x);

// Evaluates Lanczos-2 kernel weight for |x| < 2.
float lanczos2Weight(float x);

// CPU reference pixel pass (RGBA float [0..1] planar interleaved, 4 floats/pixel).
bool runReferenceSrPass(SrAlgorithm algo, const float* srcRgba, int srcW, int srcH,
                        float* dstRgba, int dstW, int dstH, float sharpness, bool denoise);

// Runs a deterministic synthetic test-pattern benchmark for numerical verification on device.
ReferenceBenchmarkResult runReferenceBenchmark(SrAlgorithm algo, int srcW, int srcH,
                                               int dstW, int dstH, float sharpness);

}  // namespace smoothnya::gfx
