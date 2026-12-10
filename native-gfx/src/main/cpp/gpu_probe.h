#pragma once

#include <cstdint>
#include <string>

namespace smoothnya::gfx {

enum class GpuVendor : int32_t {
    kUnknown = 0,
    kQualcommAdreno = 1,
    kArmMali = 2,
    kImaginationPowerVr = 3,
    kSamsungXclipse = 4,
    kAmdXclipse = 5,
    kNvidia = 6,
    kIntel = 7,
};

enum class BackendType : int32_t {
    kUnavailable = 0,
    kVulkanCompute = 1,
    kGlesFallback = 2,
};

struct GpuProbeResult {
    // Vulkan loader & device probe
    bool vulkanLoaderPresent = false;
    bool vulkanAvailable = false;
    uint32_t vulkanInstanceVersion = 0;
    uint32_t vulkanApiVersion = 0;
    uint32_t vulkanMajor = 0;
    uint32_t vulkanMinor = 0;
    uint32_t vulkanPatch = 0;
    uint32_t vendorId = 0;
    uint32_t deviceId = 0;
    uint32_t driverVersion = 0;
    std::string deviceName;
    GpuVendor vendor = GpuVendor::kUnknown;

    uint32_t subgroupSize = 0;
    uint32_t computeQueueCount = 0;
    uint32_t maxComputeWorkGroupInvocations = 0;
    uint32_t maxImageDimension2D = 0;
    bool computeQueueAvailable = false;

    bool shaderFloat16 = false;
    bool shaderInt8 = false;
    bool storage16Bit = false;
    bool ahbExternalMemory = false;
    bool samplerYcbcrConversion = false;
    bool storageImageExtendedFormats = false;
    bool storageImageReadWithoutFormat = false;
    bool storageImageWriteWithoutFormat = false;
    bool vulkanMemoryModel = false;
    bool synchronization2 = false;
    bool timelineSemaphore = false;

    // OpenGL ES 3.x + EGL probe
    bool glesAvailable = false;
    int32_t glesMajor = 0;
    int32_t glesMinor = 0;
    std::string glesRenderer;
    std::string glesVendor;
    std::string glesVersionString;
    bool eglAndroidImageNativeBuffer = false;
    bool eglAndroidGetNativeClientBuffer = false;
    bool glesExternalImageEssl3 = false;
    bool glesColorBufferHalfFloat = false;
    bool glesProgramBinarySupported = false;

    // Vendor quirks & routing
    bool hasMaliWave16Quirk = false;
    bool disableVulkanMemoryModelQuirk = false;
    BackendType recommendedBackend = BackendType::kUnavailable;
    std::string probeError;
};

GpuVendor classifyGpuVendor(uint32_t vendorId, const std::string& rendererName);
const char* gpuVendorName(GpuVendor vendor);
const char* backendTypeName(BackendType backend);

bool isVulkanLoaderPresent();
GpuProbeResult probeGpuCapabilities();

}  // namespace smoothnya::gfx
