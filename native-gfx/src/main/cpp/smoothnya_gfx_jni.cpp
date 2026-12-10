#include "gles_pipeline.h"
#include "gpu_probe.h"
#include "sr_algorithms.h"
#include "vulkan_pipeline.h"

#include <android/hardware_buffer_jni.h>
#include <android/log.h>
#include <jni.h>

#include <algorithm>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>

namespace {

constexpr const char* kLogTag = "SmoothNyaGfxJni";
constexpr const char* kNativeVersion = "smoothnya-gfx-2.1.0-vk11-gles32";

enum BackendPreference : int32_t {
    kBackendAuto = 0,
    kBackendForceVulkan = 1,
    kBackendForceGles = 2,
};

enum ProcessResultCode : int32_t {
    kProcessOkVulkan = 0,
    kProcessOkGlesFallback = 1,
    kProcessErrInvalidArgs = -1,
    kProcessErrNotInitialized = -2,
    kProcessErrAhbExtractFailed = -3,
    kProcessErrPipelineFailed = -4,
};

struct NativePipelineSession {
    std::mutex mutex;
    smoothnya::gfx::GpuProbeResult probe{};
    smoothnya::gfx::BackendType activeBackend = smoothnya::gfx::BackendType::kUnavailable;
    bool degradedToGles = false;
    bool shaderSyntaxValid = false;

    smoothnya::gfx::VulkanPipeline vulkan;
    smoothnya::gfx::GlesPipeline gles;
    smoothnya::gfx::VulkanPipelineConfig vkConfig{};
    smoothnya::gfx::GlesPipelineConfig glesConfig{};
    std::string lastError;
};

inline jboolean toJBool(bool v) {
    return static_cast<jboolean>(v ? JNI_TRUE : JNI_FALSE);
}

std::string jstringToStdString(JNIEnv* env, jstring jstr) {
    if (jstr == nullptr) {
        return {};
    }
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (chars == nullptr) {
        return {};
    }
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

bool tryFallbackToGles(NativePipelineSession& session, const std::string& reason) {
    session.degradedToGles = true;
    session.lastError = reason;
    if (!session.gles.isInitialized()) {
        if (!session.gles.init(session.glesConfig)) {
            session.activeBackend = smoothnya::gfx::BackendType::kUnavailable;
            session.lastError = reason + " | GLES fallback failed: " + session.gles.getStats().lastError;
            return false;
        }
    }
    session.activeBackend = smoothnya::gfx::BackendType::kGlesFallback;
    return true;
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeGetVersion(JNIEnv* env, jclass) {
    return env->NewStringUTF(kNativeVersion);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeIsVulkanLoaderPresent(JNIEnv*, jclass) {
    return smoothnya::gfx::isVulkanLoaderPresent() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeProbeGpuCapabilities(JNIEnv* env, jclass) {
    const smoothnya::gfx::GpuProbeResult probe = smoothnya::gfx::probeGpuCapabilities();

    jclass cls = env->FindClass("com/hzlock/coloros/nativegfx/GpuCapabilities");
    if (cls == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }

    jmethodID factory = env->GetStaticMethodID(
        cls, "fromNativeArrays",
        "([I[Z[Ljava/lang/String;)Lcom/hzlock/coloros/nativegfx/GpuCapabilities;");
    if (factory == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }

    const jint ints[] = {
        static_cast<jint>(probe.vulkanApiVersion),
        static_cast<jint>(probe.vulkanMajor),
        static_cast<jint>(probe.vulkanMinor),
        static_cast<jint>(probe.vulkanPatch),
        static_cast<jint>(probe.vendorId),
        static_cast<jint>(probe.deviceId),
        static_cast<jint>(probe.driverVersion),
        static_cast<jint>(probe.vendor),
        static_cast<jint>(probe.subgroupSize),
        static_cast<jint>(probe.computeQueueCount),
        static_cast<jint>(probe.maxComputeWorkGroupInvocations),
        static_cast<jint>(probe.maxImageDimension2D),
        static_cast<jint>(probe.glesMajor),
        static_cast<jint>(probe.glesMinor),
        static_cast<jint>(probe.recommendedBackend),
    };

    const jboolean flags[] = {
        toJBool(probe.vulkanLoaderPresent),
        toJBool(probe.vulkanAvailable),
        toJBool(probe.computeQueueAvailable),
        toJBool(probe.shaderFloat16),
        toJBool(probe.ahbExternalMemory),
        toJBool(probe.storageImageExtendedFormats),
        toJBool(probe.vulkanMemoryModel),
        toJBool(probe.synchronization2),
        toJBool(probe.glesAvailable),
        toJBool(probe.eglAndroidImageNativeBuffer),
        toJBool(probe.glesExternalImageEssl3),
        toJBool(probe.glesColorBufferHalfFloat),
        toJBool(probe.glesProgramBinarySupported),
        toJBool(probe.hasMaliWave16Quirk),
        toJBool(probe.disableVulkanMemoryModelQuirk),
    };

    jintArray jInts = env->NewIntArray(static_cast<jsize>(sizeof(ints) / sizeof(ints[0])));
    jbooleanArray jFlags = env->NewBooleanArray(static_cast<jsize>(sizeof(flags) / sizeof(flags[0])));
    jclass strCls = env->FindClass("java/lang/String");
    jobjectArray jStrings = env->NewObjectArray(4, strCls, nullptr);
    if (jInts == nullptr || jFlags == nullptr || jStrings == nullptr) {
        return nullptr;
    }

    env->SetIntArrayRegion(jInts, 0, static_cast<jsize>(sizeof(ints) / sizeof(ints[0])), ints);
    env->SetBooleanArrayRegion(jFlags, 0, static_cast<jsize>(sizeof(flags) / sizeof(flags[0])),
                               flags);

    const std::string strs[4] = {
        probe.deviceName,
        probe.glesRenderer,
        probe.glesVendor,
        probe.probeError,
    };
    for (jsize i = 0; i < 4; ++i) {
        jstring s = env->NewStringUTF(strs[i].c_str());
        env->SetObjectArrayElement(jStrings, i, s);
        env->DeleteLocalRef(s);
    }

    jobject result = env->CallStaticObjectMethod(cls, factory, jInts, jFlags, jStrings);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    return result;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeComputeFsr1Constants(
    JNIEnv* env, jclass, jint inViewportW, jint inViewportH, jint inTextureW, jint inTextureH,
    jint outW, jint outH, jfloat sharpnessStops) {
    const smoothnya::gfx::Fsr1EasuConstants easu = smoothnya::gfx::computeFsr1EasuConstants(
        static_cast<float>(inViewportW), static_cast<float>(inViewportH),
        static_cast<float>(inTextureW), static_cast<float>(inTextureH),
        static_cast<float>(outW), static_cast<float>(outH));
    const smoothnya::gfx::Fsr1RcasConstants rcas =
        smoothnya::gfx::computeFsr1RcasConstants(sharpnessStops);

    // 20 floats: con0[4], con1[4], con2[4], con3[4], linearSharp, rcasLimit, clampedStops, packBits
    const jfloat outVals[20] = {
        easu.con0[0], easu.con0[1], easu.con0[2], easu.con0[3],
        easu.con1[0], easu.con1[1], easu.con1[2], easu.con1[3],
        easu.con2[0], easu.con2[1], easu.con2[2], easu.con2[3],
        easu.con3[0], easu.con3[1], easu.con3[2], easu.con3[3],
        rcas.linearSharpness,
        rcas.rcasLimit,
        rcas.clampedStops,
        static_cast<jfloat>(rcas.con1Half2),
    };

    jfloatArray arr = env->NewFloatArray(20);
    if (arr != nullptr) {
        env->SetFloatArrayRegion(arr, 0, 20, outVals);
    }
    return arr;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeComputeCasConstants(
    JNIEnv* env, jclass, jint inW, jint inH, jint outW, jint outH, jfloat sharpness) {
    const smoothnya::gfx::CasConstants cas = smoothnya::gfx::computeCasConstants(
        static_cast<float>(inW), static_cast<float>(inH),
        static_cast<float>(outW), static_cast<float>(outH), sharpness);

    // 8 floats: const0[4], const1[4] (const1[0] is exact peak -1/lerp(8,5,sharpness)).
    const jfloat outVals[8] = {
        cas.const0[0], cas.const0[1], cas.const0[2], cas.const0[3],
        cas.const1[0], cas.const1[1], cas.const1[2], cas.const1[3],
    };

    jfloatArray arr = env->NewFloatArray(8);
    if (arr != nullptr) {
        env->SetFloatArrayRegion(arr, 0, 8, outVals);
    }
    return arr;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeInitPipeline(
    JNIEnv* env, jclass, jint algorithmId, jint backendPreference, jint srcW, jint srcH,
    jint dstW, jint dstH, jfloat sharpness, jboolean denoise, jboolean enableFp16,
    jstring jCacheDir) {
    auto session = std::make_unique<NativePipelineSession>();
    const smoothnya::gfx::SrAlgorithm algo = smoothnya::gfx::sanitizeAlgorithm(algorithmId);
    const std::string cacheDir = jstringToStdString(env, jCacheDir);

    std::string syntaxReport;
    session->shaderSyntaxValid = smoothnya::gfx::GlesPipeline::validateGlesShaderSyntax(syntaxReport);
    session->probe = smoothnya::gfx::probeGpuCapabilities();

    session->vkConfig.algorithm = algo;
    session->vkConfig.srcWidth = std::max(16, static_cast<int32_t>(srcW));
    session->vkConfig.srcHeight = std::max(16, static_cast<int32_t>(srcH));
    session->vkConfig.dstWidth = std::max(16, static_cast<int32_t>(dstW));
    session->vkConfig.dstHeight = std::max(16, static_cast<int32_t>(dstH));
    session->vkConfig.sharpness = std::max(0.0f, std::min(1.0f, static_cast<float>(sharpness)));
    session->vkConfig.denoise = (denoise == JNI_TRUE);
    session->vkConfig.enableFp16 = (enableFp16 == JNI_TRUE);
    session->vkConfig.cacheDir = cacheDir;

    session->glesConfig.algorithm = algo;
    session->glesConfig.srcWidth = session->vkConfig.srcWidth;
    session->glesConfig.srcHeight = session->vkConfig.srcHeight;
    session->glesConfig.dstWidth = session->vkConfig.dstWidth;
    session->glesConfig.dstHeight = session->vkConfig.dstHeight;
    session->glesConfig.sharpness = session->vkConfig.sharpness;
    session->glesConfig.denoise = session->vkConfig.denoise;
    session->glesConfig.cacheDir = cacheDir;

    const bool preferVulkan = (backendPreference != kBackendForceGles);
    const bool allowGlesFallback = (backendPreference != kBackendForceVulkan);

    if (preferVulkan && session->vulkan.init(session->vkConfig, session->probe)) {
        session->activeBackend = smoothnya::gfx::BackendType::kVulkanCompute;
        session->degradedToGles = false;
    } else if (allowGlesFallback) {
        const std::string vkReason = preferVulkan
                                         ? session->vulkan.getStats().lastError
                                         : "GLES backend explicitly selected";
        if (session->gles.init(session->glesConfig)) {
            session->activeBackend = smoothnya::gfx::BackendType::kGlesFallback;
            session->degradedToGles = preferVulkan;
            if (preferVulkan) {
                session->lastError = vkReason;
            }
        } else {
            session->activeBackend = smoothnya::gfx::BackendType::kUnavailable;
            session->degradedToGles = preferVulkan;
            session->lastError = vkReason + " | " + session->gles.getStats().lastError;
            __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                                "Both Vulkan and GLES pipelines failed: %s",
                                session->lastError.c_str());
            return 0;
        }
    } else {
        session->lastError = session->vulkan.getStats().lastError;
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Forced Vulkan pipeline failed: %s",
                            session->lastError.c_str());
        return 0;
    }

    return static_cast<jlong>(reinterpret_cast<uintptr_t>(session.release()));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeProcessHardwareBuffer(
    JNIEnv* env, jclass, jlong handle, jobject inputBufferObj, jobject outputBufferObj,
    jlong timestampNs) {
    if (handle == 0 || inputBufferObj == nullptr || outputBufferObj == nullptr) {
        return kProcessErrInvalidArgs;
    }

    auto* session = reinterpret_cast<NativePipelineSession*>(static_cast<uintptr_t>(handle));
    std::lock_guard<std::mutex> lock(session->mutex);
    if (session->activeBackend == smoothnya::gfx::BackendType::kUnavailable) {
        return kProcessErrNotInitialized;
    }

    AHardwareBuffer* inAhb = AHardwareBuffer_fromHardwareBuffer(env, inputBufferObj);
    AHardwareBuffer* outAhb = AHardwareBuffer_fromHardwareBuffer(env, outputBufferObj);
    if (inAhb == nullptr || outAhb == nullptr) {
        session->lastError = "AHardwareBuffer_fromHardwareBuffer returned null";
        return kProcessErrAhbExtractFailed;
    }

    if (session->activeBackend == smoothnya::gfx::BackendType::kVulkanCompute) {
        if (session->vulkan.processHardwareBuffer(inAhb, outAhb, static_cast<int64_t>(timestampNs))) {
            return kProcessOkVulkan;
        }
        if (session->vulkan.isDegradedToGles()) {
            const std::string vkErr = session->vulkan.getStats().lastError;
            if (!tryFallbackToGles(*session, vkErr)) {
                return kProcessErrPipelineFailed;
            }
            // Retry the exact same frame on OpenGL ES 3.2 immediately without dropping user output.
            if (session->gles.processHardwareBuffer(inAhb, outAhb, static_cast<int64_t>(timestampNs))) {
                return kProcessOkGlesFallback;
            }
        }
        session->lastError = session->vulkan.getStats().lastError;
        return kProcessErrPipelineFailed;
    }

    if (session->activeBackend == smoothnya::gfx::BackendType::kGlesFallback) {
        if (session->gles.processHardwareBuffer(inAhb, outAhb, static_cast<int64_t>(timestampNs))) {
            return kProcessOkGlesFallback;
        }
        session->lastError = session->gles.getStats().lastError;
        return kProcessErrPipelineFailed;
    }

    return kProcessErrNotInitialized;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeUpdateConfig(
    JNIEnv*, jclass, jlong handle, jint algorithmId, jint srcW, jint srcH, jint dstW, jint dstH,
    jfloat sharpness, jboolean denoise, jboolean enableFp16) {
    if (handle == 0) {
        return JNI_FALSE;
    }

    auto* session = reinterpret_cast<NativePipelineSession*>(static_cast<uintptr_t>(handle));
    std::lock_guard<std::mutex> lock(session->mutex);

    const smoothnya::gfx::SrAlgorithm algo = smoothnya::gfx::sanitizeAlgorithm(algorithmId);
    session->vkConfig.algorithm = algo;
    session->vkConfig.srcWidth = std::max(16, static_cast<int32_t>(srcW));
    session->vkConfig.srcHeight = std::max(16, static_cast<int32_t>(srcH));
    session->vkConfig.dstWidth = std::max(16, static_cast<int32_t>(dstW));
    session->vkConfig.dstHeight = std::max(16, static_cast<int32_t>(dstH));
    session->vkConfig.sharpness = std::max(0.0f, std::min(1.0f, static_cast<float>(sharpness)));
    session->vkConfig.denoise = (denoise == JNI_TRUE);
    session->vkConfig.enableFp16 = (enableFp16 == JNI_TRUE);

    session->glesConfig.algorithm = algo;
    session->glesConfig.srcWidth = session->vkConfig.srcWidth;
    session->glesConfig.srcHeight = session->vkConfig.srcHeight;
    session->glesConfig.dstWidth = session->vkConfig.dstWidth;
    session->glesConfig.dstHeight = session->vkConfig.dstHeight;
    session->glesConfig.sharpness = session->vkConfig.sharpness;
    session->glesConfig.denoise = session->vkConfig.denoise;

    if (session->activeBackend == smoothnya::gfx::BackendType::kVulkanCompute) {
        if (session->vulkan.updateConfig(session->vkConfig)) {
            return JNI_TRUE;
        }
        if (session->vulkan.isDegradedToGles()) {
            return tryFallbackToGles(*session, session->vulkan.getStats().lastError) ? JNI_TRUE
                                                                                     : JNI_FALSE;
        }
        return JNI_FALSE;
    }

    if (session->activeBackend == smoothnya::gfx::BackendType::kGlesFallback) {
        return session->gles.updateConfig(session->glesConfig) ? JNI_TRUE : JNI_FALSE;
    }
    return JNI_FALSE;
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeGetPipelineStats(JNIEnv* env, jclass,
                                                                         jlong handle) {
    if (handle == 0) {
        return nullptr;
    }

    auto* session = reinterpret_cast<NativePipelineSession*>(static_cast<uintptr_t>(handle));
    std::lock_guard<std::mutex> lock(session->mutex);

    jclass cls = env->FindClass("com/hzlock/coloros/nativegfx/NativePipelineStats");
    if (cls == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    jmethodID factory = env->GetStaticMethodID(
        cls, "fromNativeArrays",
        "([I[J[D[ZLjava/lang/String;)Lcom/hzlock/coloros/nativegfx/NativePipelineStats;");
    if (factory == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }

    uint64_t processed = 0;
    uint64_t dropped = 0;
    uint64_t cacheHits = 0;
    uint64_t cacheMisses = 0;
    uint32_t cacheSize = 0;
    double lastMs = 0.0;
    double avgMs = 0.0;
    bool pipeCacheLoaded = false;
    bool shaderOk = session->shaderSyntaxValid;
    std::string err = session->lastError;

    if (session->activeBackend == smoothnya::gfx::BackendType::kVulkanCompute) {
        const auto st = session->vulkan.getStats();
        processed = st.framesProcessed;
        dropped = st.framesDropped;
        cacheHits = st.ahbCacheHits;
        cacheMisses = st.ahbCacheMisses;
        cacheSize = st.ahbCacheSize;
        lastMs = st.lastFrameTimeMs;
        avgMs = st.avgFrameTimeMs;
        pipeCacheLoaded = st.pipelineCacheLoaded;
        if (!st.lastError.empty()) {
            err = st.lastError;
        }
    } else if (session->activeBackend == smoothnya::gfx::BackendType::kGlesFallback) {
        const auto st = session->gles.getStats();
        processed = st.framesProcessed;
        dropped = st.framesDropped;
        cacheHits = st.ahbCacheHits;
        cacheMisses = st.ahbCacheMisses;
        cacheSize = st.ahbCacheSize;
        lastMs = st.lastFrameTimeMs;
        avgMs = st.avgFrameTimeMs;
        pipeCacheLoaded = st.programBinarySupported;
        shaderOk = st.shaderCompileOk;
        if (!st.lastError.empty()) {
            err = st.lastError;
        }
    }

    const jint ints[2] = {
        static_cast<jint>(session->activeBackend),
        static_cast<jint>(cacheSize),
    };
    const jlong longs[4] = {
        static_cast<jlong>(processed),
        static_cast<jlong>(dropped),
        static_cast<jlong>(cacheHits),
        static_cast<jlong>(cacheMisses),
    };
    const jdouble doubles[2] = {lastMs, avgMs};
    const jboolean flags[3] = {
        toJBool(session->degradedToGles),
        toJBool(pipeCacheLoaded),
        toJBool(shaderOk),
    };

    jintArray jInts = env->NewIntArray(2);
    jlongArray jLongs = env->NewLongArray(4);
    jdoubleArray jDoubles = env->NewDoubleArray(2);
    jbooleanArray jFlags = env->NewBooleanArray(3);
    jstring jErr = env->NewStringUTF(err.c_str());
    if (jInts == nullptr || jLongs == nullptr || jDoubles == nullptr || jFlags == nullptr ||
        jErr == nullptr) {
        return nullptr;
    }

    env->SetIntArrayRegion(jInts, 0, 2, ints);
    env->SetLongArrayRegion(jLongs, 0, 4, longs);
    env->SetDoubleArrayRegion(jDoubles, 0, 2, doubles);
    env->SetBooleanArrayRegion(jFlags, 0, 3, flags);

    jobject result = env->CallStaticObjectMethod(cls, factory, jInts, jLongs, jDoubles, jFlags, jErr);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeReleasePipeline(JNIEnv*, jclass,
                                                                        jlong handle) {
    if (handle == 0) {
        return;
    }
    auto* session = reinterpret_cast<NativePipelineSession*>(static_cast<uintptr_t>(handle));
    {
        std::lock_guard<std::mutex> lock(session->mutex);
        session->vulkan.release();
        session->gles.release();
        session->activeBackend = smoothnya::gfx::BackendType::kUnavailable;
    }
    delete session;
}

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeRunReferenceBenchmark(
    JNIEnv* env, jclass, jint algorithmId, jint srcW, jint srcH, jint dstW, jint dstH,
    jfloat sharpness) {
    const smoothnya::gfx::SrAlgorithm algo = smoothnya::gfx::sanitizeAlgorithm(algorithmId);
    const smoothnya::gfx::ReferenceBenchmarkResult res = smoothnya::gfx::runReferenceBenchmark(
        algo, static_cast<int>(srcW), static_cast<int>(srcH), static_cast<int>(dstW),
        static_cast<int>(dstH), static_cast<float>(sharpness));

    const jdouble vals[7] = {
        res.elapsedMs,
        res.validOutput ? 1.0 : 0.0,
        static_cast<jdouble>(res.nanInfCount),
        static_cast<jdouble>(res.minChannel),
        static_cast<jdouble>(res.maxChannel),
        static_cast<jdouble>(res.meanLuma),
        static_cast<jdouble>(res.edgeContrastDelta),
    };

    jdoubleArray arr = env->NewDoubleArray(7);
    if (arr != nullptr) {
        env->SetDoubleArrayRegion(arr, 0, 7, vals);
    }
    return arr;
}

// ============================================================================
// Milestone 9 Append-Only Exports: Neural SR (ncnn / C++17) & Optical-Flow FG
// ============================================================================

#include "ncnn_upscaler.h"
#include "optical_flow_fg.h"

namespace {

struct NativeNeuralSrSession {
    std::mutex mutex;
    smoothnya::gfx::NcnnNeuralUpscaler upscaler;
};

struct NativeOpticalFlowSession {
    std::mutex mutex;
    smoothnya::gfx::OpticalFlowFrameGenerator generator;
};

constexpr jint kM9Ok = 0;
constexpr jint kM9ErrInvalidArgs = -1;
constexpr jint kM9ErrNotInitialized = -2;
constexpr jint kM9ErrGateBlocked = -3;
constexpr jint kM9ErrExecFailed = -4;

}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_hzlock_coloros_nativegfx_NativeNeuralSrBridge_nativeIsNcnnLinked(JNIEnv*, jclass) {
    return smoothnya::gfx::isNcnnCompiledIn() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_hzlock_coloros_nativegfx_NativeNeuralSrBridge_nativeCreateSession(
    JNIEnv*, jclass, jint topologyId, jboolean useVulkan, jboolean useFp16,
    jboolean enforceBenchmarkGate, jdouble targetBudgetMs, jint numThreads) {
    auto session = std::make_unique<NativeNeuralSrSession>();
    smoothnya::gfx::NeuralSrConfig cfg{};
    cfg.topology = smoothnya::gfx::sanitizeNeuralTopology(static_cast<int32_t>(topologyId));
    cfg.useVulkanCompute = (useVulkan == JNI_TRUE);
    cfg.useFp16Packed = (useFp16 == JNI_TRUE);
    cfg.useFp16Storage = (useFp16 == JNI_TRUE);
    cfg.useFp16Arithmetic = (useFp16 == JNI_TRUE);
    cfg.enforceBenchmarkGate = (enforceBenchmarkGate == JNI_TRUE);
    cfg.targetFrameBudgetMs = static_cast<double>(targetBudgetMs);
    cfg.numThreads = static_cast<int32_t>(numThreads);

    if (!session->upscaler.init(cfg)) {
        return 0;
    }
    return static_cast<jlong>(reinterpret_cast<uintptr_t>(session.release()));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_hzlock_coloros_nativegfx_NativeNeuralSrBridge_nativeLoadWeights(
    JNIEnv* env, jclass, jlong handle, jstring jWeightsPath, jstring jParamPath) {
    if (handle == 0 || jWeightsPath == nullptr) {
        return JNI_FALSE;
    }
    auto* session = reinterpret_cast<NativeNeuralSrSession*>(static_cast<uintptr_t>(handle));
    std::lock_guard<std::mutex> lock(session->mutex);
    const std::string weightsPath = jstringToStdString(env, jWeightsPath);
    const std::string paramPath = jstringToStdString(env, jParamPath);
    return session->upscaler.loadWeightsFromFiles(weightsPath, paramPath) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_hzlock_coloros_nativegfx_NativeNeuralSrBridge_nativeBenchmarkModel(
    JNIEnv* env, jclass, jlong handle, jint srcW, jint srcH, jdouble targetBudgetMs,
    jint warmupRuns, jint measureRuns) {
    if (handle == 0) {
        return nullptr;
    }
    auto* session = reinterpret_cast<NativeNeuralSrSession*>(static_cast<uintptr_t>(handle));
    std::lock_guard<std::mutex> lock(session->mutex);
    const smoothnya::gfx::NeuralBenchmarkResult res = session->upscaler.benchmarkModelMs(
        static_cast<int32_t>(srcW), static_cast<int32_t>(srcH),
        static_cast<double>(targetBudgetMs),
        static_cast<int32_t>(warmupRuns), static_cast<int32_t>(measureRuns));

    const jdouble vals[11] = {
        res.measuredMs,
        res.gatePassed ? 1.0 : 0.0,
        res.validOutput ? 1.0 : 0.0,
        static_cast<jdouble>(res.nanInfCount),
        res.ncnnLinked ? 1.0 : 0.0,
        res.usesNcnnVulkan ? 1.0 : 0.0,
        static_cast<jdouble>(res.srcWidth),
        static_cast<jdouble>(res.srcHeight),
        static_cast<jdouble>(res.dstWidth),
        static_cast<jdouble>(res.dstHeight),
        static_cast<jdouble>(res.edgeContrastGain),
    };
    jdoubleArray arr = env->NewDoubleArray(11);
    if (arr != nullptr) {
        env->SetDoubleArrayRegion(arr, 0, 11, vals);
    }
    return arr;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_hzlock_coloros_nativegfx_NativeNeuralSrBridge_nativeUpscaleRgba8(
    JNIEnv* env, jclass, jlong handle, jbyteArray jSrcRgba, jint srcW, jint srcH,
    jbyteArray jDstRgba, jint dstW, jint dstH) {
    if (handle == 0 || jSrcRgba == nullptr || jDstRgba == nullptr) {
        return kM9ErrInvalidArgs;
    }
    if (srcW < 16 || srcH < 16 || dstW != srcW * 2 || dstH != srcH * 2) {
        return kM9ErrInvalidArgs;
    }
    const jsize expectedSrc = static_cast<jsize>(static_cast<int64_t>(srcW) * srcH * 4);
    const jsize expectedDst = static_cast<jsize>(static_cast<int64_t>(dstW) * dstH * 4);
    if (env->GetArrayLength(jSrcRgba) < expectedSrc ||
        env->GetArrayLength(jDstRgba) < expectedDst) {
        return kM9ErrInvalidArgs;
    }

    auto* session = reinterpret_cast<NativeNeuralSrSession*>(static_cast<uintptr_t>(handle));
    std::lock_guard<std::mutex> lock(session->mutex);
    if (!session->upscaler.isInitialized()) {
        return kM9ErrNotInitialized;
    }
    if (session->upscaler.getConfig().enforceBenchmarkGate &&
        !session->upscaler.isBenchmarkGatePassed()) {
        return kM9ErrGateBlocked;
    }

    jbyte* srcPtr = env->GetByteArrayElements(jSrcRgba, nullptr);
    jbyte* dstPtr = env->GetByteArrayElements(jDstRgba, nullptr);
    if (srcPtr == nullptr || dstPtr == nullptr) {
        if (srcPtr != nullptr) {
            env->ReleaseByteArrayElements(jSrcRgba, srcPtr, JNI_ABORT);
        }
        if (dstPtr != nullptr) {
            env->ReleaseByteArrayElements(jDstRgba, dstPtr, JNI_ABORT);
        }
        return kM9ErrExecFailed;
    }

    const bool ok = session->upscaler.upscaleRgba8(
        reinterpret_cast<const uint8_t*>(srcPtr), static_cast<int32_t>(srcW),
        static_cast<int32_t>(srcH), reinterpret_cast<uint8_t*>(dstPtr),
        static_cast<int32_t>(dstW), static_cast<int32_t>(dstH));

    env->ReleaseByteArrayElements(jSrcRgba, srcPtr, JNI_ABORT);
    env->ReleaseByteArrayElements(jDstRgba, dstPtr, ok ? 0 : JNI_ABORT);
    return ok ? kM9Ok : kM9ErrExecFailed;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_hzlock_coloros_nativegfx_NativeNeuralSrBridge_nativeGetBackendName(
    JNIEnv* env, jclass, jlong handle) {
    if (handle == 0) {
        return env->NewStringUTF("unavailable");
    }
    auto* session = reinterpret_cast<NativeNeuralSrSession*>(static_cast<uintptr_t>(handle));
    std::lock_guard<std::mutex> lock(session->mutex);
    return env->NewStringUTF(session->upscaler.getBackendName().c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_hzlock_coloros_nativegfx_NativeNeuralSrBridge_nativeGetLastError(
    JNIEnv* env, jclass, jlong handle) {
    if (handle == 0) {
        return env->NewStringUTF("invalid_handle");
    }
    auto* session = reinterpret_cast<NativeNeuralSrSession*>(static_cast<uintptr_t>(handle));
    std::lock_guard<std::mutex> lock(session->mutex);
    return env->NewStringUTF(session->upscaler.getLastError().c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_hzlock_coloros_nativegfx_NativeNeuralSrBridge_nativeReleaseSession(
    JNIEnv*, jclass, jlong handle) {
    if (handle == 0) {
        return;
    }
    auto* session = reinterpret_cast<NativeNeuralSrSession*>(static_cast<uintptr_t>(handle));
    {
        std::lock_guard<std::mutex> lock(session->mutex);
        session->upscaler.release();
    }
    delete session;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_hzlock_coloros_nativegfx_NativeFrameGenBridge_nativeCreateSession(
    JNIEnv*, jclass, jint width, jint height, jint blockSize, jint searchRadius,
    jfloat sceneCutThreshold, jfloat duplicateDiffThreshold, jfloat occlusionThreshold) {
    auto session = std::make_unique<NativeOpticalFlowSession>();
    smoothnya::gfx::OpticalFlowConfig cfg{};
    cfg.width = static_cast<int32_t>(width);
    cfg.height = static_cast<int32_t>(height);
    cfg.blockSize = static_cast<int32_t>(blockSize);
    cfg.searchRadius = static_cast<int32_t>(searchRadius);
    cfg.sceneCutThreshold = static_cast<float>(sceneCutThreshold);
    cfg.duplicateDiffThreshold = static_cast<float>(duplicateDiffThreshold);
    cfg.occlusionThreshold = static_cast<float>(occlusionThreshold);

    if (!session->generator.init(cfg)) {
        return 0;
    }
    return static_cast<jlong>(reinterpret_cast<uintptr_t>(session.release()));
}

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_hzlock_coloros_nativegfx_NativeFrameGenBridge_nativeSynthesizeIntermediateRgba8(
    JNIEnv* env, jclass, jlong handle, jbyteArray jPrevRgba, jbyteArray jCurrRgba,
    jbyteArray jOutRgba, jint width, jint height, jfloat alpha) {
    if (handle == 0 || jPrevRgba == nullptr || jCurrRgba == nullptr || jOutRgba == nullptr ||
        width < 8 || height < 8) {
        return nullptr;
    }
    const jsize expectedBytes = static_cast<jsize>(static_cast<int64_t>(width) * height * 4);
    if (env->GetArrayLength(jPrevRgba) < expectedBytes ||
        env->GetArrayLength(jCurrRgba) < expectedBytes ||
        env->GetArrayLength(jOutRgba) < expectedBytes) {
        return nullptr;
    }

    auto* session = reinterpret_cast<NativeOpticalFlowSession*>(static_cast<uintptr_t>(handle));
    std::lock_guard<std::mutex> lock(session->mutex);

    jbyte* prevPtr = env->GetByteArrayElements(jPrevRgba, nullptr);
    jbyte* currPtr = env->GetByteArrayElements(jCurrRgba, nullptr);
    jbyte* outPtr = env->GetByteArrayElements(jOutRgba, nullptr);
    if (prevPtr == nullptr || currPtr == nullptr || outPtr == nullptr) {
        if (prevPtr != nullptr) {
            env->ReleaseByteArrayElements(jPrevRgba, prevPtr, JNI_ABORT);
        }
        if (currPtr != nullptr) {
            env->ReleaseByteArrayElements(jCurrRgba, currPtr, JNI_ABORT);
        }
        if (outPtr != nullptr) {
            env->ReleaseByteArrayElements(jOutRgba, outPtr, JNI_ABORT);
        }
        return nullptr;
    }

    const smoothnya::gfx::FrameSynthesisResult res = session->generator.synthesizeIntermediateFrame(
        reinterpret_cast<const uint8_t*>(prevPtr),
        reinterpret_cast<const uint8_t*>(currPtr),
        reinterpret_cast<uint8_t*>(outPtr),
        static_cast<int32_t>(width),
        static_cast<int32_t>(height),
        static_cast<float>(alpha));

    env->ReleaseByteArrayElements(jPrevRgba, prevPtr, JNI_ABORT);
    env->ReleaseByteArrayElements(jCurrRgba, currPtr, JNI_ABORT);
    env->ReleaseByteArrayElements(jOutRgba, outPtr, res.ok ? 0 : JNI_ABORT);

    const jdouble metrics[10] = {
        res.ok ? 0.0 : -4.0,
        res.synthesized ? 1.0 : 0.0,
        res.sceneCutDetected ? 1.0 : 0.0,
        res.duplicateFrameDetected ? 1.0 : 0.0,
        static_cast<jdouble>(res.occlusionRatio),
        static_cast<jdouble>(res.histogramDistance),
        static_cast<jdouble>(res.meanFrameDiff),
        static_cast<jdouble>(res.meanFlowMagnitude),
        res.elapsedMs,
        res.isSimpleLinearBlend ? 1.0 : 0.0,
    };
    jdoubleArray arr = env->NewDoubleArray(10);
    if (arr != nullptr) {
        env->SetDoubleArrayRegion(arr, 0, 10, metrics);
    }
    return arr;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_hzlock_coloros_nativegfx_NativeFrameGenBridge_nativeComputeLumaSignature(
    JNIEnv* env, jclass, jbyteArray jRgba, jint width, jint height) {
    if (jRgba == nullptr || width <= 0 || height <= 0) {
        return 0;
    }
    const jsize expectedBytes = static_cast<jsize>(static_cast<int64_t>(width) * height * 4);
    if (env->GetArrayLength(jRgba) < expectedBytes) {
        return 0;
    }
    jbyte* ptr = env->GetByteArrayElements(jRgba, nullptr);
    if (ptr == nullptr) {
        return 0;
    }
    const uint64_t sig = smoothnya::gfx::computeLumaSignature8x8(
        reinterpret_cast<const uint8_t*>(ptr),
        static_cast<int32_t>(width),
        static_cast<int32_t>(height));
    env->ReleaseByteArrayElements(jRgba, ptr, JNI_ABORT);
    return static_cast<jlong>(sig);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_hzlock_coloros_nativegfx_NativeFrameGenBridge_nativeGetMaliSafeShaderDescriptor(
    JNIEnv* env, jclass) {
    const smoothnya::gfx::OpticalFlowGpuDescriptor desc =
        smoothnya::gfx::getMaliSafeOpticalFlowShaderDescriptor();
    const std::string summary =
        "subgroupSizeAgnostic=" + std::string(desc.subgroupSizeAgnostic ? "true" : "false") +
        ";maliWave16Safe=" + std::string(desc.maliWave16Safe ? "true" : "false") +
        ";requiresVulkanMemoryModel=" +
        std::string(desc.requiresVulkanMemoryModel ? "true" : "false") +
        ";wg=" + std::to_string(desc.workgroupSizeX) + "x" + std::to_string(desc.workgroupSizeY) +
        ";maxWaves=" + std::to_string(desc.maxSubgroupsPerWorkgroup) +
        ";notes=" + desc.notes;
    return env->NewStringUTF(summary.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_hzlock_coloros_nativegfx_NativeFrameGenBridge_nativeReleaseSession(
    JNIEnv*, jclass, jlong handle) {
    if (handle == 0) {
        return;
    }
    auto* session = reinterpret_cast<NativeOpticalFlowSession*>(static_cast<uintptr_t>(handle));
    {
        std::lock_guard<std::mutex> lock(session->mutex);
        session->generator.release();
    }
    delete session;
}
