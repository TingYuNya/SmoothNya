#pragma once

#include "sr_algorithms.h"

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl32.h>
#include <GLES2/gl2ext.h>
#include <android/hardware_buffer.h>

#include <array>
#include <cstdint>
#include <string>
#include <unordered_map>

namespace smoothnya::gfx {

struct GlesPipelineConfig {
    SrAlgorithm algorithm = SrAlgorithm::kFsr1;
    int32_t srcWidth = 1280;
    int32_t srcHeight = 720;
    int32_t dstWidth = 1920;
    int32_t dstHeight = 1080;
    float sharpness = 0.8f;
    bool denoise = true;
    std::string cacheDir;
};

struct GlesPipelineStats {
    bool initialized = false;
    bool shaderCompileOk = false;
    bool halfFloatFboSupported = false;
    bool programBinarySupported = false;
    uint64_t framesProcessed = 0;
    uint64_t framesDropped = 0;
    double lastFrameTimeMs = 0.0;
    double avgFrameTimeMs = 0.0;
    uint64_t ahbCacheHits = 0;
    uint64_t ahbCacheMisses = 0;
    uint32_t ahbCacheSize = 0;
    std::string lastError;
};

class GlesPipeline {
public:
    static constexpr std::size_t kMaxAhbCacheEntries = 12;

    GlesPipeline();
    ~GlesPipeline();

    GlesPipeline(const GlesPipeline&) = delete;
    GlesPipeline& operator=(const GlesPipeline&) = delete;

    bool init(const GlesPipelineConfig& config);
    bool updateConfig(const GlesPipelineConfig& config);
    bool processHardwareBuffer(AHardwareBuffer* inAhb, AHardwareBuffer* outAhb,
                               int64_t timestampNs);
    void release();

    // Static structural validation of all GLES 3.20 and Vulkan GLSL shader templates.
    static bool validateGlesShaderSyntax(std::string& outReport);

    bool isInitialized() const { return initialized_; }
    GlesPipelineStats getStats() const;

private:
    struct ProgramHandle {
        GLuint program = 0;
        GLint uTexLoc = -1;
        GLint uFeatTexLoc = -1;
        GLint uDimensionsLoc = -1;
        GLint uConst0Loc = -1;
        GLint uConst1Loc = -1;
        GLint uCon0Loc = -1;
        GLint uCon1Loc = -1;
        GLint uOutSizeLoc = -1;
        GLint uRcasParamsLoc = -1;
        GLint uInvSizeLoc = -1;
        GLint uAnimeParamsLoc = -1;
    };

    struct IntermediateFbo {
        GLuint fbo = 0;
        GLuint texture = 0;
        int32_t width = 0;
        int32_t height = 0;
        GLenum internalFormat = GL_RGBA16F;
    };

    struct ImportedGlesAhb {
        AHardwareBuffer* retainedAhb = nullptr;
        uint64_t ahbId = 0;
        uint32_t width = 0;
        uint32_t height = 0;
        uint32_t stride = 0;
        uint32_t ahbFormat = 0;
        uint64_t ahbUsage = 0;
        GLenum target = GL_TEXTURE_EXTERNAL_OES;
        EGLImageKHR eglImage = EGL_NO_IMAGE_KHR;
        GLuint texture = 0;
        GLuint fbo = 0;
        uint64_t lastUsedTick = 0;
        bool ephemeral = false;
    };

    using AhbGetIdFn = int (*)(const AHardwareBuffer*, uint64_t*);

    bool createEglContext();
    bool makeCurrent();
    void restorePreviousContext();
    bool ensureProgramsForAlgorithm(SrAlgorithm algo);
    bool compileOrLoadProgram(SrAlgorithm algo, int passIndex, bool externalOes,
                              ProgramHandle& outHandle);
    GLuint compileShader(GLenum type, const std::string& source, std::string& outErr) const;
    bool ensureIntermediateFbo(IntermediateFbo& slot, int32_t width, int32_t height,
                               bool requireSignedHalfFloat);
    void destroyIntermediateFbo(IntermediateFbo& slot);
    void destroyAllPrograms();
    bool importAhb(AHardwareBuffer* ahb, bool asOutputTarget, ImportedGlesAhb& outEntry);
    void destroyImportedAhb(ImportedGlesAhb& entry);
    ImportedGlesAhb* acquireAhbCached(AHardwareBuffer* ahb, bool asOutputTarget,
                                      ImportedGlesAhb& ephemeralStorage);
    void evictAllAhbCache();
    std::string programBinaryPath(const std::string& key) const;
    static uint64_t fnv1a64(const std::string& s);

    AhbGetIdFn ahbGetIdFn_ = nullptr;

    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLContext context_ = EGL_NO_CONTEXT;
    EGLSurface surface_ = EGL_NO_SURFACE;
    EGLDisplay prevDisplay_ = EGL_NO_DISPLAY;
    EGLSurface prevDraw_ = EGL_NO_SURFACE;
    EGLSurface prevRead_ = EGL_NO_SURFACE;
    EGLContext prevContext_ = EGL_NO_CONTEXT;
    bool contextBound_ = false;

    PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC eglGetNativeClientBuffer_ = nullptr;
    PFNEGLCREATEIMAGEKHRPROC eglCreateImage_ = nullptr;
    PFNEGLDESTROYIMAGEKHRPROC eglDestroyImage_ = nullptr;
    PFNGLEGLIMAGETARGETTEXTURE2DOESPROC glEGLImageTargetTexture2D_ = nullptr;

    GLuint emptyVao_ = 0;
    ProgramHandle pass0Prog_{};
    ProgramHandle pass1Prog_{};
    SrAlgorithm compiledAlgo_ = SrAlgorithm::kBilinear;
    bool programsReady_ = false;

    // Ping-pong signed RGBA16F intermediate FBOs for FSR 1.0 EASU->RCAS and Anime4K CReLU.
    std::array<IntermediateFbo, 2> fboPool_{};

    std::unordered_map<uint64_t, ImportedGlesAhb> ahbCache_;
    uint64_t cacheTick_ = 0;

    GlesPipelineConfig config_{};
    std::string driverSignature_;
    bool initialized_ = false;
    bool shaderCompileOk_ = false;
    bool halfFloatFboSupported_ = false;
    bool programBinarySupported_ = false;
    bool externalEssl3Supported_ = false;

    uint64_t framesProcessed_ = 0;
    uint64_t framesDropped_ = 0;
    double lastFrameTimeMs_ = 0.0;
    double totalFrameTimeMs_ = 0.0;
    uint64_t ahbCacheHits_ = 0;
    uint64_t ahbCacheMisses_ = 0;
    std::string lastError_;
};

}  // namespace smoothnya::gfx
