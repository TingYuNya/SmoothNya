#include "gles_pipeline.h"

#include "sr_shaders.h"

#include <android/log.h>
#include <dlfcn.h>

#include <algorithm>
#include <chrono>
#include <cstring>
#include <fstream>
#include <sstream>
#include <vector>

namespace smoothnya::gfx {
namespace {

constexpr const char* kLogTag = "SmoothNyaGlesPipeline";
constexpr uint32_t kProgBinHeaderMagic = 0x534E474Cu;  // "SNGL"
constexpr uint32_t kProgBinHeaderVersion = 1U;

struct ProgramBinaryHeader {
    uint32_t magic;
    uint32_t version;
    uint32_t binaryFormat;
    uint32_t payloadBytes;
    uint64_t sourceHash;
    uint64_t driverHash;
};

bool hasToken(const std::string& list, const char* token) {
    if (list.empty() || token == nullptr || token[0] == '\0') {
        return false;
    }
    const std::size_t len = std::strlen(token);
    std::size_t pos = 0;
    while ((pos = list.find(token, pos)) != std::string::npos) {
        const bool startOk = (pos == 0) || (list[pos - 1] == ' ');
        const std::size_t end = pos + len;
        const bool endOk = (end == list.size()) || (list[end] == ' ');
        if (startOk && endOk) {
            return true;
        }
        pos = end;
    }
    return false;
}

}  // namespace

GlesPipeline::GlesPipeline() {
    ahbGetIdFn_ = reinterpret_cast<AhbGetIdFn>(dlsym(RTLD_DEFAULT, "AHardwareBuffer_getId"));
}

GlesPipeline::~GlesPipeline() {
    release();
}

uint64_t GlesPipeline::fnv1a64(const std::string& s) {
    uint64_t hash = 14695981039346656037ULL;
    for (unsigned char c : s) {
        hash ^= static_cast<uint64_t>(c);
        hash *= 1099511628211ULL;
    }
    return hash;
}

std::string GlesPipeline::programBinaryPath(const std::string& key) const {
    if (config_.cacheDir.empty()) {
        return {};
    }
    const std::string sep = (config_.cacheDir.back() == '/') ? "" : "/";
    return config_.cacheDir + sep + "smoothnya_gles_" + key + ".bin";
}

bool GlesPipeline::createEglContext() {
    prevDisplay_ = eglGetCurrentDisplay();
    prevDraw_ = eglGetCurrentSurface(EGL_DRAW);
    prevRead_ = eglGetCurrentSurface(EGL_READ);
    prevContext_ = eglGetCurrentContext();

    display_ = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display_ == EGL_NO_DISPLAY) {
        lastError_ = "eglGetDisplay failed";
        return false;
    }

    EGLint major = 0;
    EGLint minor = 0;
    if (eglInitialize(display_, &major, &minor) != EGL_TRUE) {
        lastError_ = "eglInitialize failed";
        return false;
    }

    const char* eglExtStr = eglQueryString(display_, EGL_EXTENSIONS);
    const std::string eglExts = (eglExtStr != nullptr) ? eglExtStr : "";
    const bool hasSurfaceless = hasToken(eglExts, "EGL_KHR_surfaceless_context");

    const EGLint cfgAttribs[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_SURFACE_TYPE,    EGL_PBUFFER_BIT,
        EGL_RED_SIZE,        8,
        EGL_GREEN_SIZE,      8,
        EGL_BLUE_SIZE,       8,
        EGL_ALPHA_SIZE,      8,
        EGL_NONE,
    };

    EGLConfig config = nullptr;
    EGLint numConfigs = 0;
    if (eglChooseConfig(display_, cfgAttribs, &config, 1, &numConfigs) != EGL_TRUE ||
        numConfigs <= 0) {
        lastError_ = "No EGL_OPENGL_ES3_BIT config available";
        return false;
    }

    const EGLint versions[][2] = {{3, 2}, {3, 1}, {3, 0}};
    for (const auto& ver : versions) {
        const EGLint ctxAttribs[] = {
            EGL_CONTEXT_MAJOR_VERSION, ver[0],
            EGL_CONTEXT_MINOR_VERSION, ver[1],
            EGL_NONE,
        };
        context_ = eglCreateContext(display_, config, EGL_NO_CONTEXT, ctxAttribs);
        if (context_ != EGL_NO_CONTEXT) {
            break;
        }
    }

    if (context_ == EGL_NO_CONTEXT) {
        lastError_ = "eglCreateContext failed for OpenGL ES 3.x";
        return false;
    }

    if (!hasSurfaceless) {
        const EGLint pbufAttribs[] = {
            EGL_WIDTH,  1,
            EGL_HEIGHT, 1,
            EGL_NONE,
        };
        surface_ = eglCreatePbufferSurface(display_, config, pbufAttribs);
        if (surface_ == EGL_NO_SURFACE) {
            lastError_ = "eglCreatePbufferSurface failed";
            return false;
        }
    }

    if (!makeCurrent()) {
        return false;
    }

    eglGetNativeClientBuffer_ = reinterpret_cast<PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC>(
        eglGetProcAddress("eglGetNativeClientBufferANDROID"));
    eglCreateImage_ =
        reinterpret_cast<PFNEGLCREATEIMAGEKHRPROC>(eglGetProcAddress("eglCreateImageKHR"));
    eglDestroyImage_ =
        reinterpret_cast<PFNEGLDESTROYIMAGEKHRPROC>(eglGetProcAddress("eglDestroyImageKHR"));
    glEGLImageTargetTexture2D_ = reinterpret_cast<PFNGLEGLIMAGETARGETTEXTURE2DOESPROC>(
        eglGetProcAddress("glEGLImageTargetTexture2DOES"));

    if (eglGetNativeClientBuffer_ == nullptr || eglCreateImage_ == nullptr ||
        eglDestroyImage_ == nullptr || glEGLImageTargetTexture2D_ == nullptr) {
        lastError_ = "Missing EGL/GLES AHardwareBuffer image extension entry points";
        return false;
    }

    const auto* renderer = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
    const auto* version = reinterpret_cast<const char*>(glGetString(GL_VERSION));
    driverSignature_ = std::string(renderer ? renderer : "unknown") + "|" +
                       std::string(version ? version : "unknown");

    GLint numExts = 0;
    glGetIntegerv(GL_NUM_EXTENSIONS, &numExts);
    bool hasHalfFloatExt = false;
    bool hasFloatExt = false;
    for (GLint i = 0; i < numExts; ++i) {
        const auto* ext = reinterpret_cast<const char*>(glGetStringi(GL_EXTENSIONS, static_cast<GLuint>(i)));
        if (ext == nullptr) {
            continue;
        }
        if (std::strcmp(ext, "GL_OES_EGL_image_external_essl3") == 0) {
            externalEssl3Supported_ = true;
        } else if (std::strcmp(ext, "GL_EXT_color_buffer_half_float") == 0) {
            hasHalfFloatExt = true;
        } else if (std::strcmp(ext, "GL_EXT_color_buffer_float") == 0) {
            hasFloatExt = true;
        }
    }

    GLint glMajor = 0;
    GLint glMinor = 0;
    glGetIntegerv(GL_MAJOR_VERSION, &glMajor);
    glGetIntegerv(GL_MINOR_VERSION, &glMinor);
    halfFloatFboSupported_ =
        hasHalfFloatExt || hasFloatExt || (glMajor > 3) || (glMajor == 3 && glMinor >= 2);

    GLint numBinFormats = 0;
    glGetIntegerv(GL_NUM_PROGRAM_BINARY_FORMATS, &numBinFormats);
    programBinarySupported_ = (numBinFormats > 0);

    glGenVertexArrays(1, &emptyVao_);
    return true;
}

bool GlesPipeline::makeCurrent() {
    if (display_ == EGL_NO_DISPLAY || context_ == EGL_NO_CONTEXT) {
        return false;
    }
    if (eglMakeCurrent(display_, surface_, surface_, context_) != EGL_TRUE) {
        lastError_ = "eglMakeCurrent failed";
        return false;
    }
    contextBound_ = true;
    return true;
}

void GlesPipeline::restorePreviousContext() {
    if (!contextBound_) {
        return;
    }
    if (prevDisplay_ != EGL_NO_DISPLAY && prevContext_ != EGL_NO_CONTEXT) {
        eglMakeCurrent(prevDisplay_, prevDraw_, prevRead_, prevContext_);
    } else if (display_ != EGL_NO_DISPLAY) {
        eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    }
    contextBound_ = false;
}

GLuint GlesPipeline::compileShader(GLenum type, const std::string& source,
                                   std::string& outErr) const {
    GLuint shader = glCreateShader(type);
    if (shader == 0) {
        outErr = "glCreateShader returned 0";
        return 0;
    }
    const char* srcPtr = source.c_str();
    const GLint srcLen = static_cast<GLint>(source.size());
    glShaderSource(shader, 1, &srcPtr, &srcLen);
    glCompileShader(shader);

    GLint compiled = GL_FALSE;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &compiled);
    if (compiled != GL_TRUE) {
        GLint logLen = 0;
        glGetShaderiv(shader, GL_INFO_LOG_LENGTH, &logLen);
        std::string infoLog(static_cast<std::size_t>(std::max(1, logLen)), '\0');
        GLsizei written = 0;
        glGetShaderInfoLog(shader, logLen, &written, &infoLog[0]);
        infoLog.resize(static_cast<std::size_t>(std::max(0, written)));
        outErr = "Shader compile failed: " + infoLog;
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}

bool GlesPipeline::compileOrLoadProgram(SrAlgorithm algo, int passIndex, bool externalOes,
                                        ProgramHandle& outHandle) {
    const std::string vertSrc = kGlesFullscreenVert;
    const std::string fragSrc = buildGlesFragmentShader(algo, passIndex, externalOes);
    const uint64_t sourceHash = fnv1a64(vertSrc + "\n--\n" + fragSrc);
    const uint64_t driverHash = fnv1a64(driverSignature_);

    std::ostringstream keyStream;
    keyStream << static_cast<int32_t>(algo) << "_p" << passIndex << "_"
              << (externalOes ? "ext" : "2d");
    const std::string binPath = programBinaryPath(keyStream.str());

    GLuint prog = glCreateProgram();
    if (prog == 0) {
        lastError_ = "glCreateProgram returned 0";
        return false;
    }

    bool linkedFromCache = false;
    if (programBinarySupported_ && !binPath.empty()) {
        std::ifstream ifs(binPath, std::ios::binary);
        if (ifs.is_open()) {
            ProgramBinaryHeader hdr{};
            if (ifs.read(reinterpret_cast<char*>(&hdr), sizeof(hdr)) &&
                hdr.magic == kProgBinHeaderMagic && hdr.version == kProgBinHeaderVersion &&
                hdr.sourceHash == sourceHash && hdr.driverHash == driverHash &&
                hdr.payloadBytes > 0U && hdr.payloadBytes <= (16U * 1024U * 1024U)) {
                std::vector<uint8_t> binData(hdr.payloadBytes);
                if (ifs.read(reinterpret_cast<char*>(binData.data()),
                             static_cast<std::streamsize>(hdr.payloadBytes))) {
                    glProgramBinary(prog, static_cast<GLenum>(hdr.binaryFormat), binData.data(),
                                    static_cast<GLsizei>(binData.size()));
                    GLint linked = GL_FALSE;
                    glGetProgramiv(prog, GL_LINK_STATUS, &linked);
                    linkedFromCache = (linked == GL_TRUE);
                }
            }
        }
    }

    if (!linkedFromCache) {
        std::string err;
        GLuint vs = compileShader(GL_VERTEX_SHADER, vertSrc, err);
        if (vs == 0) {
            lastError_ = err;
            glDeleteProgram(prog);
            return false;
        }
        GLuint fs = compileShader(GL_FRAGMENT_SHADER, fragSrc, err);
        if (fs == 0) {
            lastError_ = err;
            glDeleteShader(vs);
            glDeleteProgram(prog);
            return false;
        }

        glAttachShader(prog, vs);
        glAttachShader(prog, fs);
        if (programBinarySupported_) {
            glProgramParameteri(prog, GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GL_TRUE);
        }
        glLinkProgram(prog);
        glDetachShader(prog, vs);
        glDetachShader(prog, fs);
        glDeleteShader(vs);
        glDeleteShader(fs);

        GLint linked = GL_FALSE;
        glGetProgramiv(prog, GL_LINK_STATUS, &linked);
        if (linked != GL_TRUE) {
            GLint logLen = 0;
            glGetProgramiv(prog, GL_INFO_LOG_LENGTH, &logLen);
            std::string infoLog(static_cast<std::size_t>(std::max(1, logLen)), '\0');
            GLsizei written = 0;
            glGetProgramInfoLog(prog, logLen, &written, &infoLog[0]);
            infoLog.resize(static_cast<std::size_t>(std::max(0, written)));
            lastError_ = "Program link failed: " + infoLog;
            glDeleteProgram(prog);
            return false;
        }

        // Persist program binary to disk cache for zero-stutter subsequent launches.
        if (programBinarySupported_ && !binPath.empty()) {
            GLint binLen = 0;
            glGetProgramiv(prog, GL_PROGRAM_BINARY_LENGTH, &binLen);
            if (binLen > 0 && binLen <= (16 * 1024 * 1024)) {
                std::vector<uint8_t> bytes(static_cast<std::size_t>(binLen));
                GLsizei actualLen = 0;
                GLenum binFormat = 0;
                glGetProgramBinary(prog, binLen, &actualLen, &binFormat, bytes.data());
                if (actualLen > 0) {
                    ProgramBinaryHeader hdr{};
                    hdr.magic = kProgBinHeaderMagic;
                    hdr.version = kProgBinHeaderVersion;
                    hdr.binaryFormat = static_cast<uint32_t>(binFormat);
                    hdr.payloadBytes = static_cast<uint32_t>(actualLen);
                    hdr.sourceHash = sourceHash;
                    hdr.driverHash = driverHash;

                    std::ofstream ofs(binPath, std::ios::binary | std::ios::trunc);
                    if (ofs.is_open()) {
                        ofs.write(reinterpret_cast<const char*>(&hdr), sizeof(hdr));
                        ofs.write(reinterpret_cast<const char*>(bytes.data()),
                                  static_cast<std::streamsize>(actualLen));
                    }
                }
            }
        }
    }

    outHandle = ProgramHandle{};
    outHandle.program = prog;
    outHandle.uTexLoc = glGetUniformLocation(prog, "uTex");
    outHandle.uFeatTexLoc = glGetUniformLocation(prog, "uFeatTex");
    outHandle.uDimensionsLoc = glGetUniformLocation(prog, "uDimensions");
    outHandle.uConst0Loc = glGetUniformLocation(prog, "uConst0");
    outHandle.uConst1Loc = glGetUniformLocation(prog, "uConst1");
    outHandle.uCon0Loc = glGetUniformLocation(prog, "uCon0");
    outHandle.uCon1Loc = glGetUniformLocation(prog, "uCon1");
    outHandle.uOutSizeLoc = glGetUniformLocation(prog, "uOutSize");
    outHandle.uRcasParamsLoc = glGetUniformLocation(prog, "uRcasParams");
    outHandle.uInvSizeLoc = glGetUniformLocation(prog, "uInvSize");
    outHandle.uAnimeParamsLoc = glGetUniformLocation(prog, "uAnimeParams");
    return true;
}

void GlesPipeline::destroyAllPrograms() {
    if (pass0Prog_.program != 0) {
        glDeleteProgram(pass0Prog_.program);
        pass0Prog_ = ProgramHandle{};
    }
    if (pass1Prog_.program != 0) {
        glDeleteProgram(pass1Prog_.program);
        pass1Prog_ = ProgramHandle{};
    }
    programsReady_ = false;
}

bool GlesPipeline::ensureProgramsForAlgorithm(SrAlgorithm algo) {
    if (programsReady_ && compiledAlgo_ == algo) {
        return true;
    }
    destroyAllPrograms();

    const bool useExternalForInput = externalEssl3Supported_;
    if (!compileOrLoadProgram(algo, 0, useExternalForInput, pass0Prog_)) {
        shaderCompileOk_ = false;
        return false;
    }

    if (algo == SrAlgorithm::kFsr1) {
        // Pass 1 (RCAS) reads the internal GL_RGBA16F FBO via sampler2D.
        if (!compileOrLoadProgram(algo, 1, false, pass1Prog_)) {
            destroyAllPrograms();
            shaderCompileOk_ = false;
            return false;
        }
    } else if (algo == SrAlgorithm::kAnime4k) {
        // Pass 2 reads original input (external OES) + signed GL_RGBA16F uFeatTex (sampler2D).
        if (!compileOrLoadProgram(algo, 1, useExternalForInput, pass1Prog_)) {
            destroyAllPrograms();
            shaderCompileOk_ = false;
            return false;
        }
    }

    compiledAlgo_ = algo;
    programsReady_ = true;
    shaderCompileOk_ = true;
    return true;
}

bool GlesPipeline::ensureIntermediateFbo(IntermediateFbo& slot, int32_t width, int32_t height,
                                         bool requireSignedHalfFloat) {
    const GLenum desiredFormat =
        (halfFloatFboSupported_ || requireSignedHalfFloat) ? GL_RGBA16F : GL_RGBA8;
    if (slot.fbo != 0 && slot.width == width && slot.height == height &&
        slot.internalFormat == desiredFormat) {
        return true;
    }

    destroyIntermediateFbo(slot);

    glGenTextures(1, &slot.texture);
    glBindTexture(GL_TEXTURE_2D, slot.texture);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

    const GLenum pixelType = (desiredFormat == GL_RGBA16F) ? GL_HALF_FLOAT : GL_UNSIGNED_BYTE;
    glTexImage2D(GL_TEXTURE_2D, 0, static_cast<GLint>(desiredFormat), width, height, 0, GL_RGBA,
                 pixelType, nullptr);

    glGenFramebuffers(1, &slot.fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, slot.fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, slot.texture, 0);

    GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (status != GL_FRAMEBUFFER_COMPLETE && desiredFormat == GL_RGBA16F &&
        !requireSignedHalfFloat) {
        // Graceful fallback to RGBA8 when driver lacks RGBA16F color attachment support.
        halfFloatFboSupported_ = false;
        glBindTexture(GL_TEXTURE_2D, slot.texture);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                     nullptr);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, slot.texture,
                               0);
        status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        slot.internalFormat = GL_RGBA8;
    } else {
        slot.internalFormat = desiredFormat;
    }

    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glBindTexture(GL_TEXTURE_2D, 0);

    if (status != GL_FRAMEBUFFER_COMPLETE) {
        std::ostringstream oss;
        oss << "GLES intermediate FBO incomplete (status=0x" << std::hex << status << ")";
        lastError_ = oss.str();
        destroyIntermediateFbo(slot);
        return false;
    }

    slot.width = width;
    slot.height = height;
    return true;
}

void GlesPipeline::destroyIntermediateFbo(IntermediateFbo& slot) {
    if (slot.fbo != 0) {
        glDeleteFramebuffers(1, &slot.fbo);
        slot.fbo = 0;
    }
    if (slot.texture != 0) {
        glDeleteTextures(1, &slot.texture);
        slot.texture = 0;
    }
    slot.width = 0;
    slot.height = 0;
}

bool GlesPipeline::importAhb(AHardwareBuffer* ahb, bool asOutputTarget,
                             ImportedGlesAhb& outEntry) {
    if (ahb == nullptr || eglGetNativeClientBuffer_ == nullptr || eglCreateImage_ == nullptr ||
        glEGLImageTargetTexture2D_ == nullptr) {
        return false;
    }

    AHardwareBuffer_Desc desc{};
    AHardwareBuffer_describe(ahb, &desc);
    if (desc.width == 0U || desc.height == 0U) {
        return false;
    }

    EGLClientBuffer clientBuf = eglGetNativeClientBuffer_(ahb);
    if (clientBuf == nullptr) {
        lastError_ = "eglGetNativeClientBufferANDROID returned null";
        return false;
    }

    const EGLint imgAttribs[] = {
        EGL_IMAGE_PRESERVED_KHR, EGL_TRUE,
        EGL_NONE,
    };
    EGLImageKHR eglImg =
        eglCreateImage_(display_, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, clientBuf, imgAttribs);
    if (eglImg == EGL_NO_IMAGE_KHR) {
        lastError_ = "eglCreateImageKHR(EGL_NATIVE_BUFFER_ANDROID) failed";
        return false;
    }

    const GLenum target =
        (!asOutputTarget && externalEssl3Supported_) ? GL_TEXTURE_EXTERNAL_OES : GL_TEXTURE_2D;

    GLuint tex = 0;
    glGenTextures(1, &tex);
    glBindTexture(target, tex);
    glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glEGLImageTargetTexture2D_(target, static_cast<GLeglImageOES>(eglImg));

    GLuint fbo = 0;
    if (asOutputTarget) {
        glGenFramebuffers(1, &fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
        const GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        if (status != GL_FRAMEBUFFER_COMPLETE) {
            glDeleteFramebuffers(1, &fbo);
            glDeleteTextures(1, &tex);
            eglDestroyImage_(display_, eglImg);
            lastError_ = "Output AHardwareBuffer FBO attachment incomplete";
            return false;
        }
    }

    glBindTexture(target, 0);

    outEntry.retainedAhb = ahb;
    outEntry.width = desc.width;
    outEntry.height = desc.height;
    outEntry.stride = desc.stride;
    outEntry.ahbFormat = desc.format;
    outEntry.ahbUsage = desc.usage;
    outEntry.target = target;
    outEntry.eglImage = eglImg;
    outEntry.texture = tex;
    outEntry.fbo = fbo;
    return true;
}

void GlesPipeline::destroyImportedAhb(ImportedGlesAhb& entry) {
    if (entry.fbo != 0) {
        glDeleteFramebuffers(1, &entry.fbo);
        entry.fbo = 0;
    }
    if (entry.texture != 0) {
        glDeleteTextures(1, &entry.texture);
        entry.texture = 0;
    }
    if (entry.eglImage != EGL_NO_IMAGE_KHR && eglDestroyImage_ != nullptr &&
        display_ != EGL_NO_DISPLAY) {
        eglDestroyImage_(display_, entry.eglImage);
        entry.eglImage = EGL_NO_IMAGE_KHR;
    }
    if (entry.retainedAhb != nullptr && !entry.ephemeral) {
        AHardwareBuffer_release(entry.retainedAhb);
    }
    entry.retainedAhb = nullptr;
}

GlesPipeline::ImportedGlesAhb* GlesPipeline::acquireAhbCached(AHardwareBuffer* ahb,
                                                              bool asOutputTarget,
                                                              ImportedGlesAhb& ephemeralStorage) {
    AHardwareBuffer_Desc desc{};
    AHardwareBuffer_describe(ahb, &desc);

    uint64_t ahbId = 0;
    const bool hasStableId = (ahbGetIdFn_ != nullptr) && (ahbGetIdFn_(ahb, &ahbId) == 0);
    if (!hasStableId) {
        ++ahbCacheMisses_;
        ephemeralStorage = ImportedGlesAhb{};
        ephemeralStorage.ephemeral = true;
        if (!importAhb(ahb, asOutputTarget, ephemeralStorage)) {
            return nullptr;
        }
        return &ephemeralStorage;
    }

    const uint64_t key = ahbId ^ (asOutputTarget ? (1ULL << 63U) : 0ULL);
    auto it = ahbCache_.find(key);
    if (it != ahbCache_.end()) {
        ImportedGlesAhb& cached = it->second;
        if (cached.width == desc.width && cached.height == desc.height &&
            cached.stride == desc.stride && cached.ahbFormat == desc.format &&
            cached.ahbUsage == desc.usage) {
            cached.lastUsedTick = ++cacheTick_;
            ++ahbCacheHits_;
            return &cached;
        }
        destroyImportedAhb(cached);
        ahbCache_.erase(it);
    }

    ++ahbCacheMisses_;
    if (ahbCache_.size() >= kMaxAhbCacheEntries) {
        auto oldest = ahbCache_.begin();
        for (auto iter = ahbCache_.begin(); iter != ahbCache_.end(); ++iter) {
            if (iter->second.lastUsedTick < oldest->second.lastUsedTick) {
                oldest = iter;
            }
        }
        destroyImportedAhb(oldest->second);
        ahbCache_.erase(oldest);
    }

    ImportedGlesAhb fresh{};
    fresh.ahbId = ahbId;
    fresh.ephemeral = false;
    if (!importAhb(ahb, asOutputTarget, fresh)) {
        return nullptr;
    }
    AHardwareBuffer_acquire(ahb);
    fresh.lastUsedTick = ++cacheTick_;
    auto [inserted, ok] = ahbCache_.emplace(key, fresh);
    (void)ok;
    return &inserted->second;
}

void GlesPipeline::evictAllAhbCache() {
    for (auto& kv : ahbCache_) {
        destroyImportedAhb(kv.second);
    }
    ahbCache_.clear();
}

bool GlesPipeline::init(const GlesPipelineConfig& config) {
    release();
    config_ = config;
    lastError_.clear();

    if (!createEglContext()) {
        release();
        return false;
    }

    if (!ensureProgramsForAlgorithm(config_.algorithm)) {
        release();
        return false;
    }

    initialized_ = true;
    __android_log_print(ANDROID_LOG_INFO, kLogTag,
                        "GLES 3.2 fallback ready (algo=%s, halfFloatFbo=%d, progBin=%d)",
                        algorithmName(config_.algorithm), halfFloatFboSupported_ ? 1 : 0,
                        programBinarySupported_ ? 1 : 0);
    return true;
}

bool GlesPipeline::updateConfig(const GlesPipelineConfig& config) {
    config_ = config;
    if (!initialized_) {
        return false;
    }
    if (!makeCurrent()) {
        return false;
    }
    return ensureProgramsForAlgorithm(config_.algorithm);
}

bool GlesPipeline::processHardwareBuffer(AHardwareBuffer* inAhb, AHardwareBuffer* outAhb,
                                         int64_t timestampNs) {
    (void)timestampNs;
    if (!initialized_ || inAhb == nullptr || outAhb == nullptr) {
        return false;
    }
    if (!makeCurrent()) {
        ++framesDropped_;
        return false;
    }

    const auto t0 = std::chrono::steady_clock::now();

    ImportedGlesAhb ephemeralIn{};
    ImportedGlesAhb ephemeralOut{};
    ImportedGlesAhb* inEntry = acquireAhbCached(inAhb, false, ephemeralIn);
    ImportedGlesAhb* outEntry = acquireAhbCached(outAhb, true, ephemeralOut);
    if (inEntry == nullptr || outEntry == nullptr) {
        if (ephemeralIn.ephemeral) {
            destroyImportedAhb(ephemeralIn);
        }
        if (ephemeralOut.ephemeral) {
            destroyImportedAhb(ephemeralOut);
        }
        ++framesDropped_;
        return false;
    }

    const int32_t srcW = static_cast<int32_t>(inEntry->width);
    const int32_t srcH = static_cast<int32_t>(inEntry->height);
    const int32_t dstW = static_cast<int32_t>(outEntry->width);
    const int32_t dstH = static_cast<int32_t>(outEntry->height);

    glDisable(GL_DEPTH_TEST);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_BLEND);
    glBindVertexArray(emptyVao_);

    bool renderOk = true;
    if (config_.algorithm == SrAlgorithm::kFsr1) {
        // Pass 1: EASU -> RGBA16F intermediate FBO at dstW x dstH.
        if (!ensureIntermediateFbo(fboPool_[0], dstW, dstH, false)) {
            renderOk = false;
        } else {
            const Fsr1EasuConstants easu = computeFsr1EasuConstants(
                static_cast<float>(srcW), static_cast<float>(srcH),
                static_cast<float>(srcW), static_cast<float>(srcH),
                static_cast<float>(dstW), static_cast<float>(dstH));
            const Fsr1RcasConstants rcas =
                computeFsr1RcasConstants(uiSharpnessToRcasStops(config_.sharpness));

            glBindFramebuffer(GL_FRAMEBUFFER, fboPool_[0].fbo);
            glViewport(0, 0, dstW, dstH);
            glUseProgram(pass0Prog_.program);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(inEntry->target, inEntry->texture);
            if (pass0Prog_.uTexLoc >= 0) {
                glUniform1i(pass0Prog_.uTexLoc, 0);
            }
            if (pass0Prog_.uCon0Loc >= 0) {
                glUniform4fv(pass0Prog_.uCon0Loc, 1, easu.con0.data());
            }
            if (pass0Prog_.uCon1Loc >= 0) {
                glUniform4fv(pass0Prog_.uCon1Loc, 1, easu.con1.data());
            }
            if (pass0Prog_.uOutSizeLoc >= 0) {
                glUniform4f(pass0Prog_.uOutSizeLoc, static_cast<float>(dstW),
                            static_cast<float>(dstH), 1.0f / static_cast<float>(dstW),
                            1.0f / static_cast<float>(dstH));
            }
            glDrawArrays(GL_TRIANGLES, 0, 3);

            // Pass 2: RCAS -> Output AHB FBO.
            glBindFramebuffer(GL_FRAMEBUFFER, outEntry->fbo);
            glViewport(0, 0, dstW, dstH);
            glUseProgram(pass1Prog_.program);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, fboPool_[0].texture);
            if (pass1Prog_.uTexLoc >= 0) {
                glUniform1i(pass1Prog_.uTexLoc, 0);
            }
            if (pass1Prog_.uRcasParamsLoc >= 0) {
                glUniform4f(pass1Prog_.uRcasParamsLoc, rcas.linearSharpness, rcas.rcasLimit,
                            config_.denoise ? 1.0f : 0.0f, 0.0f);
            }
            if (pass1Prog_.uInvSizeLoc >= 0) {
                glUniform4f(pass1Prog_.uInvSizeLoc, 1.0f / static_cast<float>(dstW),
                            1.0f / static_cast<float>(dstH), 0.0f, 0.0f);
            }
            glDrawArrays(GL_TRIANGLES, 0, 3);
        }
    } else if (config_.algorithm == SrAlgorithm::kAnime4k) {
        // Pass 1: Signed Sobel + Laplacian + local maxL into GL_RGBA16F intermediate FBO.
        if (!ensureIntermediateFbo(fboPool_[1], srcW, srcH, true)) {
            renderOk = false;
        } else {
            glBindFramebuffer(GL_FRAMEBUFFER, fboPool_[1].fbo);
            glViewport(0, 0, srcW, srcH);
            glUseProgram(pass0Prog_.program);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(inEntry->target, inEntry->texture);
            if (pass0Prog_.uTexLoc >= 0) {
                glUniform1i(pass0Prog_.uTexLoc, 0);
            }
            if (pass0Prog_.uDimensionsLoc >= 0) {
                glUniform4f(pass0Prog_.uDimensionsLoc, static_cast<float>(srcW),
                            static_cast<float>(srcH), 1.0f / static_cast<float>(srcW),
                            1.0f / static_cast<float>(srcH));
            }
            glDrawArrays(GL_TRIANGLES, 0, 3);

            // Pass 2: CReLU edge restoration + highlight clamp -> Output AHB FBO.
            const float strength =
                0.15f + 0.45f * std::max(0.0f, std::min(1.0f, config_.sharpness));
            glBindFramebuffer(GL_FRAMEBUFFER, outEntry->fbo);
            glViewport(0, 0, dstW, dstH);
            glUseProgram(pass1Prog_.program);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(inEntry->target, inEntry->texture);
            if (pass1Prog_.uTexLoc >= 0) {
                glUniform1i(pass1Prog_.uTexLoc, 0);
            }
            glActiveTexture(GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_2D, fboPool_[1].texture);
            if (pass1Prog_.uFeatTexLoc >= 0) {
                glUniform1i(pass1Prog_.uFeatTexLoc, 1);
            }
            if (pass1Prog_.uAnimeParamsLoc >= 0) {
                glUniform4f(pass1Prog_.uAnimeParamsLoc, strength, 0.0f, 0.0f, 0.0f);
            }
            glDrawArrays(GL_TRIANGLES, 0, 3);
        }
    } else {
        // Single-pass: Bilinear, Bicubic, Lanczos-2, or FidelityFX CAS.
        glBindFramebuffer(GL_FRAMEBUFFER, outEntry->fbo);
        glViewport(0, 0, dstW, dstH);
        glUseProgram(pass0Prog_.program);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(inEntry->target, inEntry->texture);
        if (pass0Prog_.uTexLoc >= 0) {
            glUniform1i(pass0Prog_.uTexLoc, 0);
        }
        if (pass0Prog_.uDimensionsLoc >= 0) {
            glUniform4f(pass0Prog_.uDimensionsLoc, static_cast<float>(srcW),
                        static_cast<float>(srcH), 1.0f / static_cast<float>(srcW),
                        1.0f / static_cast<float>(srcH));
        }
        if (config_.algorithm == SrAlgorithm::kCas) {
            const CasConstants cas = computeCasConstants(
                static_cast<float>(srcW), static_cast<float>(srcH),
                static_cast<float>(dstW), static_cast<float>(dstH), config_.sharpness);
            if (pass0Prog_.uConst0Loc >= 0) {
                glUniform4fv(pass0Prog_.uConst0Loc, 1, cas.const0.data());
            }
            if (pass0Prog_.uConst1Loc >= 0) {
                glUniform4fv(pass0Prog_.uConst1Loc, 1, cas.const1.data());
            }
        }
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glBindVertexArray(0);

    if (ephemeralIn.ephemeral || ephemeralOut.ephemeral) {
        glFinish();
        if (ephemeralIn.ephemeral) {
            destroyImportedAhb(ephemeralIn);
        }
        if (ephemeralOut.ephemeral) {
            destroyImportedAhb(ephemeralOut);
        }
    } else {
        glFlush();
    }

    const GLenum glErr = glGetError();
    if (glErr != GL_NO_ERROR) {
        std::ostringstream oss;
        oss << "OpenGL ES draw error (GLenum=0x" << std::hex << glErr << ")";
        lastError_ = oss.str();
        renderOk = false;
    }

    const auto t1 = std::chrono::steady_clock::now();
    if (renderOk) {
        lastFrameTimeMs_ = std::chrono::duration<double, std::milli>(t1 - t0).count();
        totalFrameTimeMs_ += lastFrameTimeMs_;
        ++framesProcessed_;
    } else {
        ++framesDropped_;
    }
    return renderOk;
}

bool GlesPipeline::validateGlesShaderSyntax(std::string& outReport) {
    std::ostringstream oss;
    bool allOk = true;

    const SrAlgorithm algos[] = {
        SrAlgorithm::kBilinear, SrAlgorithm::kBicubic, SrAlgorithm::kLanczos2,
        SrAlgorithm::kCas,      SrAlgorithm::kFsr1,    SrAlgorithm::kAnime4k,
    };

    for (SrAlgorithm algo : algos) {
        const int passes =
            (algo == SrAlgorithm::kFsr1 || algo == SrAlgorithm::kAnime4k) ? 2 : 1;
        for (int pass = 0; pass < passes; ++pass) {
            for (bool ext : {false, true}) {
                const std::string src = buildGlesFragmentShader(algo, pass, ext);
                const std::size_t verPos = src.find("#version 320 es");
                const std::size_t precPos = src.find("precision highp float;");
                const std::size_t extPos =
                    src.find("#extension GL_OES_EGL_image_external_essl3 : require");
                const std::size_t mainPos = src.find("void main()");
                const std::size_t outPos = src.find("fragColor");

                const bool ok = (verPos == 0U) && (precPos != std::string::npos) &&
                                (mainPos != std::string::npos) && (outPos != std::string::npos) &&
                                (!ext || (extPos != std::string::npos && extPos < precPos));
                if (!ok) {
                    allOk = false;
                    oss << "GLES shader check failed for " << algorithmName(algo) << " pass="
                        << pass << " ext=" << (ext ? 1 : 0) << "; ";
                }
            }

            for (bool fp16 : {false, true}) {
                const std::string vkSrc = buildVulkanComputeShaderTemplate(algo, pass, fp16);
                const bool ok = (vkSrc.find("#version 450") == 0U) &&
                                (vkSrc.find("local_size_x = 8, local_size_y = 8") !=
                                 std::string::npos) &&
                                (vkSrc.find("void main()") != std::string::npos) &&
                                (!fp16 || vkSrc.find("float16_t") != std::string::npos);
                if (!ok) {
                    allOk = false;
                    oss << "Vulkan compute shader check failed for " << algorithmName(algo)
                        << " pass=" << pass << " fp16=" << (fp16 ? 1 : 0) << "; ";
                }
            }
        }
    }

    if (allOk) {
        outReport = "All GLES 3.20 and Vulkan 1.1 compute shader templates validated cleanly";
    } else {
        outReport = oss.str();
    }
    return allOk;
}

void GlesPipeline::release() {
    if (display_ != EGL_NO_DISPLAY && context_ != EGL_NO_CONTEXT) {
        if (makeCurrent()) {
            evictAllAhbCache();
            destroyAllPrograms();
            destroyIntermediateFbo(fboPool_[0]);
            destroyIntermediateFbo(fboPool_[1]);
            if (emptyVao_ != 0) {
                glDeleteVertexArrays(1, &emptyVao_);
                emptyVao_ = 0;
            }
        }
        restorePreviousContext();
        eglDestroyContext(display_, context_);
        context_ = EGL_NO_CONTEXT;
    }

    if (display_ != EGL_NO_DISPLAY && surface_ != EGL_NO_SURFACE) {
        eglDestroySurface(display_, surface_);
        surface_ = EGL_NO_SURFACE;
    }
    // Intentionally do NOT call eglTerminate(EGL_DEFAULT_DISPLAY) on Android.
    display_ = EGL_NO_DISPLAY;
    initialized_ = false;
}

GlesPipelineStats GlesPipeline::getStats() const {
    GlesPipelineStats st{};
    st.initialized = initialized_;
    st.shaderCompileOk = shaderCompileOk_;
    st.halfFloatFboSupported = halfFloatFboSupported_;
    st.programBinarySupported = programBinarySupported_;
    st.framesProcessed = framesProcessed_;
    st.framesDropped = framesDropped_;
    st.lastFrameTimeMs = lastFrameTimeMs_;
    st.avgFrameTimeMs =
        (framesProcessed_ > 0U) ? (totalFrameTimeMs_ / static_cast<double>(framesProcessed_)) : 0.0;
    st.ahbCacheHits = ahbCacheHits_;
    st.ahbCacheMisses = ahbCacheMisses_;
    st.ahbCacheSize = static_cast<uint32_t>(ahbCache_.size());
    st.lastError = lastError_;
    return st;
}

}  // namespace smoothnya::gfx
