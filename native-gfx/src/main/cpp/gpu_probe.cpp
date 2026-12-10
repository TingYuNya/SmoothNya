#include "gpu_probe.h"

#ifndef VK_USE_PLATFORM_ANDROID_KHR
#define VK_USE_PLATFORM_ANDROID_KHR 1
#endif
#ifndef VK_NO_PROTOTYPES
#define VK_NO_PROTOTYPES 1
#endif

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl32.h>
#include <GLES2/gl2ext.h>
#include <android/log.h>
#include <dlfcn.h>
#include <vulkan/vulkan.h>

#include <algorithm>
#include <cctype>
#include <cstring>
#include <sstream>
#include <vector>

namespace smoothnya::gfx {
namespace {

constexpr const char* kLogTag = "SmoothNyaGpuProbe";

std::string toLowerCopy(const std::string& input) {
    std::string out = input;
    std::transform(out.begin(), out.end(), out.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return out;
}

bool hasExtensionToken(const std::string& extensionList, const char* needle) {
    if (extensionList.empty() || needle == nullptr || needle[0] == '\0') {
        return false;
    }
    const std::size_t needleLen = std::strlen(needle);
    std::size_t pos = 0;
    while ((pos = extensionList.find(needle, pos)) != std::string::npos) {
        const bool startOk = (pos == 0) || (extensionList[pos - 1] == ' ');
        const std::size_t endPos = pos + needleLen;
        const bool endOk = (endPos == extensionList.size()) || (extensionList[endPos] == ' ');
        if (startOk && endOk) {
            return true;
        }
        pos = endPos;
    }
    return false;
}

bool hasVkDeviceExtension(const std::vector<VkExtensionProperties>& exts, const char* name) {
    for (const auto& ext : exts) {
        if (std::strcmp(ext.extensionName, name) == 0) {
            return true;
        }
    }
    return false;
}

void appendError(std::string& target, const std::string& msg) {
    if (msg.empty()) {
        return;
    }
    if (!target.empty()) {
        target += "; ";
    }
    target += msg;
}

template <typename Fn>
Fn loadVkInstanceProc(PFN_vkGetInstanceProcAddr getProc, VkInstance instance, const char* name) {
    return reinterpret_cast<Fn>(getProc(instance, name));
}

void probeVulkan(GpuProbeResult& out) {
    void* lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (lib == nullptr) {
        out.vulkanLoaderPresent = false;
        appendError(out.probeError, "libvulkan.so not present");
        return;
    }
    out.vulkanLoaderPresent = true;

    struct LibGuard {
        void* handle;
        ~LibGuard() {
            if (handle != nullptr) {
                dlclose(handle);
            }
        }
    } libGuard{lib};

    auto vkGetInstanceProcAddrFn =
        reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(lib, "vkGetInstanceProcAddr"));
    if (vkGetInstanceProcAddrFn == nullptr) {
        appendError(out.probeError, "vkGetInstanceProcAddr missing in libvulkan.so");
        return;
    }

    auto vkEnumerateInstanceVersionFn =
        loadVkInstanceProc<PFN_vkEnumerateInstanceVersion>(vkGetInstanceProcAddrFn, VK_NULL_HANDLE,
                                                           "vkEnumerateInstanceVersion");
    uint32_t instanceVersion = VK_API_VERSION_1_0;
    if (vkEnumerateInstanceVersionFn != nullptr) {
        uint32_t queried = VK_API_VERSION_1_0;
        if (vkEnumerateInstanceVersionFn(&queried) == VK_SUCCESS && queried >= VK_API_VERSION_1_0) {
            instanceVersion = queried;
        }
    }
    out.vulkanInstanceVersion = instanceVersion;

    auto vkCreateInstanceFn = loadVkInstanceProc<PFN_vkCreateInstance>(
        vkGetInstanceProcAddrFn, VK_NULL_HANDLE, "vkCreateInstance");
    if (vkCreateInstanceFn == nullptr) {
        appendError(out.probeError, "vkCreateInstance missing");
        return;
    }

    // Request Vulkan 1.1 if loader supports >= 1.1; stay at 1.0 otherwise so legacy devices never fail.
    const uint32_t requestedApi =
        (instanceVersion >= VK_API_VERSION_1_1) ? VK_API_VERSION_1_1 : VK_API_VERSION_1_0;

    VkApplicationInfo appInfo{};
    appInfo.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    appInfo.pApplicationName = "SmoothNyaGpuProbe";
    appInfo.applicationVersion = VK_MAKE_VERSION(2, 0, 0);
    appInfo.pEngineName = "SmoothNyaGfx";
    appInfo.engineVersion = VK_MAKE_VERSION(2, 0, 0);
    appInfo.apiVersion = requestedApi;

    VkInstanceCreateInfo createInfo{};
    createInfo.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    createInfo.pApplicationInfo = &appInfo;

    VkInstance instance = VK_NULL_HANDLE;
    VkResult res = vkCreateInstanceFn(&createInfo, nullptr, &instance);
    if (res != VK_SUCCESS && requestedApi > VK_API_VERSION_1_0) {
        appInfo.apiVersion = VK_API_VERSION_1_0;
        res = vkCreateInstanceFn(&createInfo, nullptr, &instance);
    }
    if (res != VK_SUCCESS || instance == VK_NULL_HANDLE) {
        std::ostringstream oss;
        oss << "vkCreateInstance failed (VkResult=" << static_cast<int>(res) << ")";
        appendError(out.probeError, oss.str());
        return;
    }

    auto vkDestroyInstanceFn = loadVkInstanceProc<PFN_vkDestroyInstance>(
        vkGetInstanceProcAddrFn, instance, "vkDestroyInstance");
    struct InstanceGuard {
        VkInstance inst;
        PFN_vkDestroyInstance destroyFn;
        ~InstanceGuard() {
            if (inst != VK_NULL_HANDLE && destroyFn != nullptr) {
                destroyFn(inst, nullptr);
            }
        }
    } instGuard{instance, vkDestroyInstanceFn};

    auto vkEnumeratePhysicalDevicesFn = loadVkInstanceProc<PFN_vkEnumeratePhysicalDevices>(
        vkGetInstanceProcAddrFn, instance, "vkEnumeratePhysicalDevices");
    auto vkGetPhysicalDevicePropertiesFn = loadVkInstanceProc<PFN_vkGetPhysicalDeviceProperties>(
        vkGetInstanceProcAddrFn, instance, "vkGetPhysicalDeviceProperties");
    auto vkGetPhysicalDeviceFeaturesFn = loadVkInstanceProc<PFN_vkGetPhysicalDeviceFeatures>(
        vkGetInstanceProcAddrFn, instance, "vkGetPhysicalDeviceFeatures");
    auto vkGetPhysicalDeviceQueueFamilyPropertiesFn =
        loadVkInstanceProc<PFN_vkGetPhysicalDeviceQueueFamilyProperties>(
            vkGetInstanceProcAddrFn, instance, "vkGetPhysicalDeviceQueueFamilyProperties");
    auto vkEnumerateDeviceExtensionPropertiesFn =
        loadVkInstanceProc<PFN_vkEnumerateDeviceExtensionProperties>(
            vkGetInstanceProcAddrFn, instance, "vkEnumerateDeviceExtensionProperties");

    if (vkEnumeratePhysicalDevicesFn == nullptr || vkGetPhysicalDevicePropertiesFn == nullptr ||
        vkGetPhysicalDeviceFeaturesFn == nullptr ||
        vkGetPhysicalDeviceQueueFamilyPropertiesFn == nullptr ||
        vkEnumerateDeviceExtensionPropertiesFn == nullptr) {
        appendError(out.probeError, "Core Vulkan physical device entry points missing");
        return;
    }

    uint32_t gpuCount = 0;
    res = vkEnumeratePhysicalDevicesFn(instance, &gpuCount, nullptr);
    if (res != VK_SUCCESS || gpuCount == 0) {
        appendError(out.probeError, "No Vulkan physical devices enumerated");
        return;
    }

    std::vector<VkPhysicalDevice> gpus(gpuCount);
    res = vkEnumeratePhysicalDevicesFn(instance, &gpuCount, gpus.data());
    if (res != VK_SUCCESS || gpuCount == 0) {
        appendError(out.probeError, "Failed to retrieve Vulkan physical devices");
        return;
    }

    // Prefer integrated/discrete hardware GPU over CPU software rasterizer.
    VkPhysicalDevice chosen = gpus[0];
    VkPhysicalDeviceProperties chosenProps{};
    vkGetPhysicalDevicePropertiesFn(chosen, &chosenProps);
    for (uint32_t i = 1; i < gpuCount; ++i) {
        VkPhysicalDeviceProperties props{};
        vkGetPhysicalDevicePropertiesFn(gpus[i], &props);
        const bool chosenIsHw =
            chosenProps.deviceType == VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU ||
            chosenProps.deviceType == VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU;
        const bool candidateIsHw =
            props.deviceType == VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU ||
            props.deviceType == VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU;
        if (candidateIsHw && !chosenIsHw) {
            chosen = gpus[i];
            chosenProps = props;
        }
    }

    out.vulkanAvailable = true;
    out.vulkanApiVersion = chosenProps.apiVersion;
    out.vulkanMajor = VK_API_VERSION_MAJOR(chosenProps.apiVersion);
    out.vulkanMinor = VK_API_VERSION_MINOR(chosenProps.apiVersion);
    out.vulkanPatch = VK_API_VERSION_PATCH(chosenProps.apiVersion);
    out.vendorId = chosenProps.vendorID;
    out.deviceId = chosenProps.deviceID;
    out.driverVersion = chosenProps.driverVersion;
    out.deviceName = chosenProps.deviceName;
    out.vendor = classifyGpuVendor(chosenProps.vendorID, out.deviceName);
    out.maxComputeWorkGroupInvocations = chosenProps.limits.maxComputeWorkGroupInvocations;
    out.maxImageDimension2D = chosenProps.limits.maxImageDimension2D;

    // Queue families
    uint32_t qfCount = 0;
    vkGetPhysicalDeviceQueueFamilyPropertiesFn(chosen, &qfCount, nullptr);
    if (qfCount > 0) {
        std::vector<VkQueueFamilyProperties> qfProps(qfCount);
        vkGetPhysicalDeviceQueueFamilyPropertiesFn(chosen, &qfCount, qfProps.data());
        for (const auto& qf : qfProps) {
            if ((qf.queueFlags & VK_QUEUE_COMPUTE_BIT) != 0 && qf.queueCount > 0) {
                out.computeQueueAvailable = true;
                out.computeQueueCount += qf.queueCount;
            }
        }
    }

    // Core 1.0 features
    VkPhysicalDeviceFeatures coreFeatures{};
    vkGetPhysicalDeviceFeaturesFn(chosen, &coreFeatures);
    out.storageImageExtendedFormats = (coreFeatures.shaderStorageImageExtendedFormats == VK_TRUE);
    out.storageImageReadWithoutFormat =
        (coreFeatures.shaderStorageImageReadWithoutFormat == VK_TRUE);
    out.storageImageWriteWithoutFormat =
        (coreFeatures.shaderStorageImageWriteWithoutFormat == VK_TRUE);

    // Device extensions
    uint32_t extCount = 0;
    std::vector<VkExtensionProperties> deviceExts;
    if (vkEnumerateDeviceExtensionPropertiesFn(chosen, nullptr, &extCount, nullptr) == VK_SUCCESS &&
        extCount > 0) {
        deviceExts.resize(extCount);
        if (vkEnumerateDeviceExtensionPropertiesFn(chosen, nullptr, &extCount, deviceExts.data()) !=
            VK_SUCCESS) {
            deviceExts.clear();
        }
    }

    out.ahbExternalMemory = hasVkDeviceExtension(
        deviceExts, VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME);
    out.samplerYcbcrConversion =
        (chosenProps.apiVersion >= VK_API_VERSION_1_1) ||
        hasVkDeviceExtension(deviceExts, VK_KHR_SAMPLER_YCBCR_CONVERSION_EXTENSION_NAME);
    const bool hasFloat16Ext =
        hasVkDeviceExtension(deviceExts, VK_KHR_SHADER_FLOAT16_INT8_EXTENSION_NAME);
    const bool has16BitStorageExt =
        (chosenProps.apiVersion >= VK_API_VERSION_1_1) ||
        hasVkDeviceExtension(deviceExts, VK_KHR_16BIT_STORAGE_EXTENSION_NAME);
    const bool hasMemModelExt =
        hasVkDeviceExtension(deviceExts, VK_KHR_VULKAN_MEMORY_MODEL_EXTENSION_NAME);
    out.synchronization2 =
        (chosenProps.apiVersion >= VK_API_VERSION_1_3) ||
        hasVkDeviceExtension(deviceExts, VK_KHR_SYNCHRONIZATION_2_EXTENSION_NAME);
    out.timelineSemaphore =
        (chosenProps.apiVersion >= VK_API_VERSION_1_2) ||
        hasVkDeviceExtension(deviceExts, VK_KHR_TIMELINE_SEMAPHORE_EXTENSION_NAME);

    // Vulkan 1.1+ extended properties/features (guarded strictly so pre-1.1/Mali drivers stay safe).
    if (requestedApi >= VK_API_VERSION_1_1 && chosenProps.apiVersion >= VK_API_VERSION_1_1) {
        auto vkGetPhysicalDeviceProperties2Fn =
            loadVkInstanceProc<PFN_vkGetPhysicalDeviceProperties2>(
                vkGetInstanceProcAddrFn, instance, "vkGetPhysicalDeviceProperties2");
        if (vkGetPhysicalDeviceProperties2Fn != nullptr) {
            VkPhysicalDeviceSubgroupProperties subgroupProps{};
            subgroupProps.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_PROPERTIES;
            VkPhysicalDeviceProperties2 props2{};
            props2.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2;
            props2.pNext = &subgroupProps;
            vkGetPhysicalDeviceProperties2Fn(chosen, &props2);
            out.subgroupSize = subgroupProps.subgroupSize;
        }

        auto vkGetPhysicalDeviceFeatures2Fn = loadVkInstanceProc<PFN_vkGetPhysicalDeviceFeatures2>(
            vkGetInstanceProcAddrFn, instance, "vkGetPhysicalDeviceFeatures2");
        if (vkGetPhysicalDeviceFeatures2Fn != nullptr) {
            VkPhysicalDeviceFeatures2 features2{};
            features2.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2;

            // Use extension-specific structs rather than Vulkan12/13 monolithic structs on pre-1.3
            // drivers (avoids Mali driver corruption observed in lsfg-vk-android).
            VkPhysicalDeviceShaderFloat16Int8Features fp16Features{};
            fp16Features.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_FLOAT16_INT8_FEATURES;

            VkPhysicalDevice16BitStorageFeatures storage16Features{};
            storage16Features.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_16BIT_STORAGE_FEATURES;

            VkPhysicalDeviceVulkanMemoryModelFeatures memModelFeatures{};
            memModelFeatures.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_MEMORY_MODEL_FEATURES;

            void** tail = &features2.pNext;
            if (hasFloat16Ext || chosenProps.apiVersion >= VK_API_VERSION_1_2) {
                *tail = &fp16Features;
                tail = &fp16Features.pNext;
            }
            if (has16BitStorageExt) {
                *tail = &storage16Features;
                tail = &storage16Features.pNext;
            }
            if (hasMemModelExt || chosenProps.apiVersion >= VK_API_VERSION_1_2) {
                *tail = &memModelFeatures;
                tail = &memModelFeatures.pNext;
            }

            vkGetPhysicalDeviceFeatures2Fn(chosen, &features2);

            out.shaderFloat16 = (fp16Features.shaderFloat16 == VK_TRUE);
            out.shaderInt8 = (fp16Features.shaderInt8 == VK_TRUE);
            out.storage16Bit = (storage16Features.storageBuffer16BitAccess == VK_TRUE) ||
                               (storage16Features.uniformAndStorageBuffer16BitAccess == VK_TRUE);
            out.vulkanMemoryModel = (memModelFeatures.vulkanMemoryModel == VK_TRUE);
        }
    }

    // Apply known mobile GPU quirks.
    if (out.vendor == GpuVendor::kArmMali) {
        if (out.subgroupSize > 0 && out.subgroupSize <= 16) {
            out.hasMaliWave16Quirk = true;
        }
        // Mali Bifrost/Valhall drivers (G57/G68/G77) may report vulkanMemoryModel but fault
        // with VK_ERROR_DEVICE_LOST on compute dispatch when enabled; keep it disabled by default.
        out.disableVulkanMemoryModelQuirk = true;
    }
}

void probeGles(GpuProbeResult& out) {
    // Save caller thread's current EGL state and NEVER call eglTerminate on EGL_DEFAULT_DISPLAY
    // (Android HWUI / RenderThread shares the default EGL display process-wide).
    const EGLDisplay prevDisplay = eglGetCurrentDisplay();
    const EGLSurface prevDraw = eglGetCurrentSurface(EGL_DRAW);
    const EGLSurface prevRead = eglGetCurrentSurface(EGL_READ);
    const EGLContext prevContext = eglGetCurrentContext();

    EGLDisplay display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display == EGL_NO_DISPLAY) {
        appendError(out.probeError, "eglGetDisplay returned EGL_NO_DISPLAY");
        return;
    }

    EGLint eglMajor = 0;
    EGLint eglMinor = 0;
    if (eglInitialize(display, &eglMajor, &eglMinor) != EGL_TRUE) {
        appendError(out.probeError, "eglInitialize failed");
        return;
    }

    const char* eglExtCStr = eglQueryString(display, EGL_EXTENSIONS);
    const std::string eglExts = (eglExtCStr != nullptr) ? eglExtCStr : "";
    out.eglAndroidImageNativeBuffer =
        hasExtensionToken(eglExts, "EGL_ANDROID_image_native_buffer");
    out.eglAndroidGetNativeClientBuffer =
        hasExtensionToken(eglExts, "EGL_ANDROID_get_native_client_buffer");
    const bool hasSurfaceless = hasExtensionToken(eglExts, "EGL_KHR_surfaceless_context");

    const EGLint configAttribs[] = {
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
    if (eglChooseConfig(display, configAttribs, &config, 1, &numConfigs) != EGL_TRUE ||
        numConfigs <= 0) {
        appendError(out.probeError, "No EGL_OPENGL_ES3_BIT config available");
        return;
    }

    EGLContext probeCtx = EGL_NO_CONTEXT;
    const EGLint versions[][2] = {{3, 2}, {3, 1}, {3, 0}};
    for (const auto& ver : versions) {
        const EGLint ctxAttribs[] = {
            EGL_CONTEXT_MAJOR_VERSION, ver[0],
            EGL_CONTEXT_MINOR_VERSION, ver[1],
            EGL_NONE,
        };
        probeCtx = eglCreateContext(display, config, EGL_NO_CONTEXT, ctxAttribs);
        if (probeCtx != EGL_NO_CONTEXT) {
            break;
        }
    }

    if (probeCtx == EGL_NO_CONTEXT) {
        appendError(out.probeError, "Failed to create OpenGL ES 3.x probe context");
        return;
    }

    EGLSurface probeSurface = EGL_NO_SURFACE;
    bool madeCurrent = false;
    if (hasSurfaceless) {
        madeCurrent = (eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, probeCtx) == EGL_TRUE);
    }
    if (!madeCurrent) {
        const EGLint pbufferAttribs[] = {
            EGL_WIDTH,  1,
            EGL_HEIGHT, 1,
            EGL_NONE,
        };
        probeSurface = eglCreatePbufferSurface(display, config, pbufferAttribs);
        if (probeSurface != EGL_NO_SURFACE) {
            madeCurrent = (eglMakeCurrent(display, probeSurface, probeSurface, probeCtx) == EGL_TRUE);
        }
    }

    struct EglProbeGuard {
        EGLDisplay dpy;
        EGLSurface surf;
        EGLContext ctx;
        EGLDisplay prevDpy;
        EGLSurface prevDrawSurf;
        EGLSurface prevReadSurf;
        EGLContext prevCtx;
        ~EglProbeGuard() {
            if (prevDpy != EGL_NO_DISPLAY && prevCtx != EGL_NO_CONTEXT) {
                eglMakeCurrent(prevDpy, prevDrawSurf, prevReadSurf, prevCtx);
            } else if (dpy != EGL_NO_DISPLAY) {
                eglMakeCurrent(dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            }
            if (surf != EGL_NO_SURFACE) {
                eglDestroySurface(dpy, surf);
            }
            if (ctx != EGL_NO_CONTEXT) {
                eglDestroyContext(dpy, ctx);
            }
        }
    } guard{display, probeSurface, probeCtx, prevDisplay, prevDraw, prevRead, prevContext};

    if (!madeCurrent) {
        appendError(out.probeError, "eglMakeCurrent failed for GLES 3.x probe");
        return;
    }

    out.glesAvailable = true;
    GLint glMajor = 0;
    GLint glMinor = 0;
    glGetIntegerv(GL_MAJOR_VERSION, &glMajor);
    glGetIntegerv(GL_MINOR_VERSION, &glMinor);
    out.glesMajor = static_cast<int32_t>(glMajor);
    out.glesMinor = static_cast<int32_t>(glMinor);

    const auto* rendererStr = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
    const auto* vendorStr = reinterpret_cast<const char*>(glGetString(GL_VENDOR));
    const auto* versionStr = reinterpret_cast<const char*>(glGetString(GL_VERSION));
    if (rendererStr != nullptr) {
        out.glesRenderer = rendererStr;
    }
    if (vendorStr != nullptr) {
        out.glesVendor = vendorStr;
    }
    if (versionStr != nullptr) {
        out.glesVersionString = versionStr;
    }

    if (out.vendor == GpuVendor::kUnknown) {
        out.vendor = classifyGpuVendor(out.vendorId, out.glesRenderer + " " + out.glesVendor);
    }

    GLint numExts = 0;
    glGetIntegerv(GL_NUM_EXTENSIONS, &numExts);
    bool hasHalfFloatColorBuf = false;
    bool hasFloatColorBuf = false;
    bool hasExternalEssl3 = false;
    bool hasProgramBinaryExt = false;

    for (GLint i = 0; i < numExts; ++i) {
        const auto* ext = reinterpret_cast<const char*>(glGetStringi(GL_EXTENSIONS, static_cast<GLuint>(i)));
        if (ext == nullptr) {
            continue;
        }
        if (std::strcmp(ext, "GL_OES_EGL_image_external_essl3") == 0) {
            hasExternalEssl3 = true;
        } else if (std::strcmp(ext, "GL_EXT_color_buffer_half_float") == 0) {
            hasHalfFloatColorBuf = true;
        } else if (std::strcmp(ext, "GL_EXT_color_buffer_float") == 0) {
            hasFloatColorBuf = true;
        } else if (std::strcmp(ext, "GL_OES_get_program_binary") == 0) {
            hasProgramBinaryExt = true;
        }
    }

    GLint numBinaryFormats = 0;
    glGetIntegerv(GL_NUM_PROGRAM_BINARY_FORMATS, &numBinaryFormats);

    out.glesExternalImageEssl3 = hasExternalEssl3;
    // GLES 3.2 guarantees color-renderable RGBA16F when EXT_color_buffer_half_float or
    // EXT_color_buffer_float is present; record explicitly so Anime4K/FSR1 can verify FBO safety.
    out.glesColorBufferHalfFloat = hasHalfFloatColorBuf || hasFloatColorBuf || (out.glesMajor > 3) ||
                                   (out.glesMajor == 3 && out.glesMinor >= 2);
    out.glesProgramBinarySupported = (numBinaryFormats > 0) || hasProgramBinaryExt;
}

}  // namespace

GpuVendor classifyGpuVendor(uint32_t vendorId, const std::string& rendererName) {
    switch (vendorId) {
        case 0x5143:
            return GpuVendor::kQualcommAdreno;
        case 0x13B5:
            return GpuVendor::kArmMali;
        case 0x1010:
            return GpuVendor::kImaginationPowerVr;
        case 0x144D:
            return GpuVendor::kSamsungXclipse;
        case 0x1002:
            return GpuVendor::kAmdXclipse;
        case 0x10DE:
            return GpuVendor::kNvidia;
        case 0x8086:
            return GpuVendor::kIntel;
        default:
            break;
    }

    const std::string lower = toLowerCopy(rendererName);
    if (lower.find("adreno") != std::string::npos || lower.find("qualcomm") != std::string::npos) {
        return GpuVendor::kQualcommAdreno;
    }
    if (lower.find("mali") != std::string::npos || lower.find("immortalis") != std::string::npos ||
        lower.find("arm") != std::string::npos) {
        return GpuVendor::kArmMali;
    }
    if (lower.find("powervr") != std::string::npos ||
        lower.find("imagination") != std::string::npos) {
        return GpuVendor::kImaginationPowerVr;
    }
    if (lower.find("xclipse") != std::string::npos || lower.find("samsung") != std::string::npos) {
        return GpuVendor::kSamsungXclipse;
    }
    if (lower.find("amd") != std::string::npos || lower.find("radeon") != std::string::npos) {
        return GpuVendor::kAmdXclipse;
    }
    if (lower.find("nvidia") != std::string::npos || lower.find("tegra") != std::string::npos) {
        return GpuVendor::kNvidia;
    }
    if (lower.find("intel") != std::string::npos) {
        return GpuVendor::kIntel;
    }
    return GpuVendor::kUnknown;
}

const char* gpuVendorName(GpuVendor vendor) {
    switch (vendor) {
        case GpuVendor::kQualcommAdreno:
            return "QUALCOMM_ADRENO";
        case GpuVendor::kArmMali:
            return "ARM_MALI";
        case GpuVendor::kImaginationPowerVr:
            return "IMAGINATION_POWERVR";
        case GpuVendor::kSamsungXclipse:
            return "SAMSUNG_XCLIPSE";
        case GpuVendor::kAmdXclipse:
            return "AMD_XCLIPSE";
        case GpuVendor::kNvidia:
            return "NVIDIA";
        case GpuVendor::kIntel:
            return "INTEL";
        case GpuVendor::kUnknown:
        default:
            return "UNKNOWN";
    }
}

const char* backendTypeName(BackendType backend) {
    switch (backend) {
        case BackendType::kVulkanCompute:
            return "VULKAN_COMPUTE";
        case BackendType::kGlesFallback:
            return "GLES_FALLBACK";
        case BackendType::kUnavailable:
        default:
            return "UNAVAILABLE";
    }
}

bool isVulkanLoaderPresent() {
    void* lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (lib != nullptr) {
        dlclose(lib);
        return true;
    }
    return false;
}

GpuProbeResult probeGpuCapabilities() {
    GpuProbeResult result{};
    probeVulkan(result);
    probeGles(result);

    const bool vkComputeReady = result.vulkanAvailable &&
                                result.vulkanApiVersion >= VK_API_VERSION_1_1 &&
                                result.computeQueueAvailable && result.ahbExternalMemory;
    const bool glesReady = result.glesAvailable && result.glesMajor >= 3 &&
                           result.eglAndroidImageNativeBuffer;

    if (vkComputeReady) {
        result.recommendedBackend = BackendType::kVulkanCompute;
    } else if (glesReady) {
        result.recommendedBackend = BackendType::kGlesFallback;
    } else {
        result.recommendedBackend = BackendType::kUnavailable;
    }

    __android_log_print(
        ANDROID_LOG_INFO, kLogTag,
        "Probe complete: vendor=%s vk=%d(%u.%u.%u, ahb=%d, fp16=%d, sg=%u) gles=%d(%d.%d, halfFbo=%d) rec=%s",
        gpuVendorName(result.vendor), result.vulkanAvailable ? 1 : 0, result.vulkanMajor,
        result.vulkanMinor, result.vulkanPatch, result.ahbExternalMemory ? 1 : 0,
        result.shaderFloat16 ? 1 : 0, result.subgroupSize, result.glesAvailable ? 1 : 0,
        result.glesMajor, result.glesMinor, result.glesColorBufferHalfFloat ? 1 : 0,
        backendTypeName(result.recommendedBackend));

    return result;
}

}  // namespace smoothnya::gfx
