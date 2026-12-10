#include "vulkan_pipeline.h"

#include <android/log.h>
#include <dlfcn.h>

#include <algorithm>
#include <chrono>
#include <cstring>
#include <fstream>
#include <limits>
#include <sstream>

namespace smoothnya::gfx {
namespace {

constexpr const char* kLogTag = "SmoothNyaVkPipeline";
constexpr uint32_t kPipelineCacheHeaderMagic = 0x534E564Bu;  // "SNVK"
constexpr uint32_t kPipelineCacheHeaderVersion = 1U;
constexpr uint64_t kFenceWaitTimeoutNs = 100ULL * 1000ULL * 1000ULL;  // 100 ms

struct PipelineCacheFileHeader {
    uint32_t magic;
    uint32_t version;
    uint32_t vendorId;
    uint32_t deviceId;
    uint8_t pipelineCacheUuid[VK_UUID_SIZE];
    uint32_t payloadBytes;
};

template <typename Fn>
bool loadInstFn(PFN_vkGetInstanceProcAddr getter, VkInstance inst, const char* name, Fn& out) {
    out = reinterpret_cast<Fn>(getter(inst, name));
    return out != nullptr;
}

template <typename Fn>
bool loadDevFn(PFN_vkGetDeviceProcAddr getter, VkDevice dev, const char* name, Fn& out) {
    out = reinterpret_cast<Fn>(getter(dev, name));
    return out != nullptr;
}

bool hasExtension(const std::vector<VkExtensionProperties>& list, const char* name) {
    for (const auto& ext : list) {
        if (std::strcmp(ext.extensionName, name) == 0) {
            return true;
        }
    }
    return false;
}

VkFormat mapAhbFormatFallback(uint32_t ahbFormat) {
    switch (ahbFormat) {
        case AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM:
        case AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM:
            return VK_FORMAT_R8G8B8A8_UNORM;
        case AHARDWAREBUFFER_FORMAT_R16G16B16A16_FLOAT:
            return VK_FORMAT_R16G16B16A16_SFLOAT;
        case AHARDWAREBUFFER_FORMAT_R10G10B10A2_UNORM:
            return VK_FORMAT_A2B10G10R10_UNORM_PACK32;
        case AHARDWAREBUFFER_FORMAT_R5G6B5_UNORM:
            return VK_FORMAT_R5G6B5_UNORM_PACK16;
        default:
            return VK_FORMAT_UNDEFINED;
    }
}

std::string buildPipelineCachePath(const std::string& cacheDir) {
    if (cacheDir.empty()) {
        return {};
    }
    if (cacheDir.back() == '/') {
        return cacheDir + "smoothnya_vk_pipeline.cache";
    }
    return cacheDir + "/smoothnya_vk_pipeline.cache";
}

}  // namespace

VulkanPipeline::VulkanPipeline() {
    ahbGetIdFn_ = reinterpret_cast<AhbGetIdFn>(dlsym(RTLD_DEFAULT, "AHardwareBuffer_getId"));
}

VulkanPipeline::~VulkanPipeline() {
    release();
}

bool VulkanPipeline::loadVulkanLibrary() {
    vulkanLib_ = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (vulkanLib_ == nullptr) {
        markDegraded("libvulkan.so unavailable via dlopen");
        return false;
    }

    vk_.getInstanceProcAddr =
        reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(vulkanLib_, "vkGetInstanceProcAddr"));
    if (vk_.getInstanceProcAddr == nullptr) {
        markDegraded("vkGetInstanceProcAddr missing in libvulkan.so");
        return false;
    }

    loadInstFn(vk_.getInstanceProcAddr, VK_NULL_HANDLE, "vkEnumerateInstanceVersion",
               vk_.enumerateInstanceVersion);
    if (!loadInstFn(vk_.getInstanceProcAddr, VK_NULL_HANDLE, "vkCreateInstance",
                    vk_.createInstance)) {
        markDegraded("vkCreateInstance missing");
        return false;
    }
    return true;
}

bool VulkanPipeline::init(const VulkanPipelineConfig& config, const GpuProbeResult& probe) {
    release();
    config_ = config;
    degradedToGles_ = false;
    lastError_.clear();

    if (!probe.vulkanAvailable || probe.vulkanApiVersion < VK_API_VERSION_1_1 ||
        !probe.computeQueueAvailable || !probe.ahbExternalMemory) {
        markDegraded("GPU probe indicates Vulkan 1.1 Compute + AHB import unsupported");
        return false;
    }

    if (!loadVulkanLibrary()) {
        return false;
    }

    uint32_t instanceVersion = VK_API_VERSION_1_1;
    if (vk_.enumerateInstanceVersion != nullptr) {
        uint32_t queried = VK_API_VERSION_1_0;
        if (vk_.enumerateInstanceVersion(&queried) == VK_SUCCESS && queried >= VK_API_VERSION_1_1) {
            instanceVersion = std::min(queried, static_cast<uint32_t>(VK_API_VERSION_1_2));
        }
    }

    VkApplicationInfo appInfo{};
    appInfo.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    appInfo.pApplicationName = "SmoothNyaGfx";
    appInfo.applicationVersion = VK_MAKE_VERSION(2, 0, 0);
    appInfo.pEngineName = "SmoothNyaNativeSr";
    appInfo.engineVersion = VK_MAKE_VERSION(2, 0, 0);
    appInfo.apiVersion = instanceVersion;

    VkInstanceCreateInfo instInfo{};
    instInfo.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    instInfo.pApplicationInfo = &appInfo;

    VkResult res = vk_.createInstance(&instInfo, nullptr, &instance_);
    if (res != VK_SUCCESS || instance_ == VK_NULL_HANDLE) {
        std::ostringstream oss;
        oss << "vkCreateInstance failed (VkResult=" << static_cast<int>(res) << ")";
        markDegraded(oss.str());
        return false;
    }

    const bool instFnsOk =
        loadInstFn(vk_.getInstanceProcAddr, instance_, "vkDestroyInstance", vk_.destroyInstance) &&
        loadInstFn(vk_.getInstanceProcAddr, instance_, "vkEnumeratePhysicalDevices",
                   vk_.enumeratePhysicalDevices) &&
        loadInstFn(vk_.getInstanceProcAddr, instance_, "vkGetPhysicalDeviceProperties",
                   vk_.getPhysicalDeviceProperties) &&
        loadInstFn(vk_.getInstanceProcAddr, instance_, "vkGetPhysicalDeviceFeatures",
                   vk_.getPhysicalDeviceFeatures) &&
        loadInstFn(vk_.getInstanceProcAddr, instance_, "vkGetPhysicalDeviceMemoryProperties",
                   vk_.getPhysicalDeviceMemoryProperties) &&
        loadInstFn(vk_.getInstanceProcAddr, instance_, "vkGetPhysicalDeviceQueueFamilyProperties",
                   vk_.getPhysicalDeviceQueueFamilyProperties) &&
        loadInstFn(vk_.getInstanceProcAddr, instance_, "vkEnumerateDeviceExtensionProperties",
                   vk_.enumerateDeviceExtensionProperties) &&
        loadInstFn(vk_.getInstanceProcAddr, instance_, "vkCreateDevice", vk_.createDevice) &&
        loadInstFn(vk_.getInstanceProcAddr, instance_, "vkGetDeviceProcAddr",
                   vk_.getDeviceProcAddr);
    if (!instFnsOk) {
        markDegraded("Failed to resolve required Vulkan instance functions");
        return false;
    }

    if (!selectPhysicalDeviceAndCreateDevice(probe)) {
        return false;
    }

    loadPipelineCacheFromDisk();

    if (!createDescriptorAndSamplerResources() || !createRingResources()) {
        return false;
    }

    const int32_t interW = std::max(16, config_.dstWidth);
    const int32_t interH = std::max(16, config_.dstHeight);
    if (!createIntermediateImage(interW, interH)) {
        return false;
    }

    initialized_ = true;
    __android_log_print(ANDROID_LOG_INFO, kLogTag,
                        "Vulkan 1.1 compute runtime ready on %s (queueFamily=%u, ring=%u, cacheLoaded=%d)",
                        deviceProps_.deviceName, computeQueueFamily_, kFramesInFlight,
                        pipelineCacheLoaded_ ? 1 : 0);
    return true;
}

bool VulkanPipeline::selectPhysicalDeviceAndCreateDevice(const GpuProbeResult& probe) {
    uint32_t count = 0;
    if (vk_.enumeratePhysicalDevices(instance_, &count, nullptr) != VK_SUCCESS || count == 0) {
        markDegraded("No Vulkan physical devices available");
        return false;
    }

    std::vector<VkPhysicalDevice> gpus(count);
    if (vk_.enumeratePhysicalDevices(instance_, &count, gpus.data()) != VK_SUCCESS) {
        markDegraded("Failed to enumerate Vulkan physical devices");
        return false;
    }

    VkPhysicalDevice chosen = VK_NULL_HANDLE;
    uint32_t chosenQueueFamily = 0;
    std::vector<VkExtensionProperties> chosenExts;

    for (VkPhysicalDevice candidate : gpus) {
        VkPhysicalDeviceProperties props{};
        vk_.getPhysicalDeviceProperties(candidate, &props);
        if (props.apiVersion < VK_API_VERSION_1_1) {
            continue;
        }

        uint32_t extCount = 0;
        if (vk_.enumerateDeviceExtensionProperties(candidate, nullptr, &extCount, nullptr) !=
                VK_SUCCESS ||
            extCount == 0) {
            continue;
        }
        std::vector<VkExtensionProperties> exts(extCount);
        if (vk_.enumerateDeviceExtensionProperties(candidate, nullptr, &extCount, exts.data()) !=
            VK_SUCCESS) {
            continue;
        }
        if (!hasExtension(exts, VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME)) {
            continue;
        }

        uint32_t qfCount = 0;
        vk_.getPhysicalDeviceQueueFamilyProperties(candidate, &qfCount, nullptr);
        std::vector<VkQueueFamilyProperties> qfs(qfCount);
        vk_.getPhysicalDeviceQueueFamilyProperties(candidate, &qfCount, qfs.data());

        // Prefer a queue supporting both COMPUTE and TRANSFER (needed for AHB blit/compute).
        uint32_t foundFamily = std::numeric_limits<uint32_t>::max();
        for (uint32_t i = 0; i < qfCount; ++i) {
            const VkQueueFlags flags = qfs[i].queueFlags;
            if ((flags & VK_QUEUE_COMPUTE_BIT) != 0 && (flags & VK_QUEUE_GRAPHICS_BIT) != 0) {
                foundFamily = i;
                break;
            }
            if ((flags & VK_QUEUE_COMPUTE_BIT) != 0 &&
                foundFamily == std::numeric_limits<uint32_t>::max()) {
                foundFamily = i;
            }
        }
        if (foundFamily == std::numeric_limits<uint32_t>::max()) {
            continue;
        }

        chosen = candidate;
        chosenQueueFamily = foundFamily;
        chosenExts = std::move(exts);
        deviceProps_ = props;
        break;
    }

    if (chosen == VK_NULL_HANDLE) {
        markDegraded("No Vulkan 1.1 physical device with compute queue + AHB extension found");
        return false;
    }

    physicalDevice_ = chosen;
    computeQueueFamily_ = chosenQueueFamily;
    vk_.getPhysicalDeviceMemoryProperties(physicalDevice_, &memProps_);

    VkPhysicalDeviceFeatures supportedFeatures{};
    vk_.getPhysicalDeviceFeatures(physicalDevice_, &supportedFeatures);

    VkPhysicalDeviceFeatures enabledFeatures{};
    storageImageExtendedFormats_ = (supportedFeatures.shaderStorageImageExtendedFormats == VK_TRUE);
    if (storageImageExtendedFormats_) {
        enabledFeatures.shaderStorageImageExtendedFormats = VK_TRUE;
    }
    if (supportedFeatures.shaderStorageImageWriteWithoutFormat == VK_TRUE) {
        enabledFeatures.shaderStorageImageWriteWithoutFormat = VK_TRUE;
    }

    std::vector<const char*> enabledExts;
    enabledExts.push_back(VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME);
    const char* optionalDeps[] = {
        VK_KHR_EXTERNAL_MEMORY_EXTENSION_NAME,
        VK_KHR_DEDICATED_ALLOCATION_EXTENSION_NAME,
        VK_KHR_GET_MEMORY_REQUIREMENTS_2_EXTENSION_NAME,
        VK_KHR_BIND_MEMORY_2_EXTENSION_NAME,
        VK_KHR_SAMPLER_YCBCR_CONVERSION_EXTENSION_NAME,
        VK_KHR_MAINTENANCE1_EXTENSION_NAME,
        VK_KHR_EXTERNAL_SEMAPHORE_FD_EXTENSION_NAME,
    };
    for (const char* dep : optionalDeps) {
        if (hasExtension(chosenExts, dep)) {
            enabledExts.push_back(dep);
        }
    }

    // Conditionally enable FP16 arithmetic if requested and supported.
    // Explicitly avoid requesting vulkanMemoryModel on Mali Bifrost/Valhall (prevents DEVICE_LOST).
    VkPhysicalDeviceShaderFloat16Int8Features fp16Feature{};
    fp16Feature.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_FLOAT16_INT8_FEATURES;
    bool chainFp16 = false;
    if (config_.enableFp16 && probe.shaderFloat16) {
        const bool fp16ExtPresent =
            hasExtension(chosenExts, VK_KHR_SHADER_FLOAT16_INT8_EXTENSION_NAME);
        if (fp16ExtPresent) {
            enabledExts.push_back(VK_KHR_SHADER_FLOAT16_INT8_EXTENSION_NAME);
            fp16Feature.shaderFloat16 = VK_TRUE;
            chainFp16 = true;
        } else if (deviceProps_.apiVersion >= VK_API_VERSION_1_2) {
            fp16Feature.shaderFloat16 = VK_TRUE;
            chainFp16 = true;
        }
    }

    const float queuePriority = 1.0f;
    VkDeviceQueueCreateInfo queueInfo{};
    queueInfo.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
    queueInfo.queueFamilyIndex = computeQueueFamily_;
    queueInfo.queueCount = 1;
    queueInfo.pQueuePriorities = &queuePriority;

    VkDeviceCreateInfo devInfo{};
    devInfo.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
    devInfo.pNext = chainFp16 ? static_cast<const void*>(&fp16Feature) : nullptr;
    devInfo.queueCreateInfoCount = 1;
    devInfo.pQueueCreateInfos = &queueInfo;
    devInfo.enabledExtensionCount = static_cast<uint32_t>(enabledExts.size());
    devInfo.ppEnabledExtensionNames = enabledExts.data();
    devInfo.pEnabledFeatures = &enabledFeatures;

    VkResult res = vk_.createDevice(physicalDevice_, &devInfo, nullptr, &device_);
    if (res != VK_SUCCESS || device_ == VK_NULL_HANDLE) {
        std::ostringstream oss;
        oss << "vkCreateDevice failed (VkResult=" << static_cast<int>(res) << ")";
        markDegraded(oss.str());
        return false;
    }

    const bool devFnsOk =
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroyDevice", vk_.destroyDevice) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkGetDeviceQueue", vk_.getDeviceQueue) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDeviceWaitIdle", vk_.deviceWaitIdle) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreateCommandPool", vk_.createCommandPool) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroyCommandPool", vk_.destroyCommandPool) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkAllocateCommandBuffers",
                  vk_.allocateCommandBuffers) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkResetCommandBuffer", vk_.resetCommandBuffer) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkBeginCommandBuffer", vk_.beginCommandBuffer) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkEndCommandBuffer", vk_.endCommandBuffer) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreateFence", vk_.createFence) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroyFence", vk_.destroyFence) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkWaitForFences", vk_.waitForFences) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkResetFences", vk_.resetFences) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreateSemaphore", vk_.createSemaphore) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroySemaphore", vk_.destroySemaphore) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkQueueSubmit", vk_.queueSubmit) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreateDescriptorPool",
                  vk_.createDescriptorPool) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroyDescriptorPool",
                  vk_.destroyDescriptorPool) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreateDescriptorSetLayout",
                  vk_.createDescriptorSetLayout) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroyDescriptorSetLayout",
                  vk_.destroyDescriptorSetLayout) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkAllocateDescriptorSets",
                  vk_.allocateDescriptorSets) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkUpdateDescriptorSets",
                  vk_.updateDescriptorSets) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreatePipelineLayout",
                  vk_.createPipelineLayout) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroyPipelineLayout",
                  vk_.destroyPipelineLayout) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreatePipelineCache",
                  vk_.createPipelineCache) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroyPipelineCache",
                  vk_.destroyPipelineCache) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkGetPipelineCacheData",
                  vk_.getPipelineCacheData) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreateShaderModule", vk_.createShaderModule) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroyShaderModule",
                  vk_.destroyShaderModule) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreateComputePipelines",
                  vk_.createComputePipelines) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroyPipeline", vk_.destroyPipeline) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreateSampler", vk_.createSampler) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroySampler", vk_.destroySampler) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreateBuffer", vk_.createBuffer) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroyBuffer", vk_.destroyBuffer) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkGetBufferMemoryRequirements",
                  vk_.getBufferMemoryRequirements) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkBindBufferMemory", vk_.bindBufferMemory) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreateImage", vk_.createImage) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroyImage", vk_.destroyImage) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkGetImageMemoryRequirements",
                  vk_.getImageMemoryRequirements) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkBindImageMemory", vk_.bindImageMemory) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCreateImageView", vk_.createImageView) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkDestroyImageView", vk_.destroyImageView) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkAllocateMemory", vk_.allocateMemory) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkFreeMemory", vk_.freeMemory) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkMapMemory", vk_.mapMemory) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkUnmapMemory", vk_.unmapMemory) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCmdPipelineBarrier", vk_.cmdPipelineBarrier) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCmdBindPipeline", vk_.cmdBindPipeline) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCmdBindDescriptorSets",
                  vk_.cmdBindDescriptorSets) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCmdDispatch", vk_.cmdDispatch) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkCmdBlitImage", vk_.cmdBlitImage) &&
        loadDevFn(vk_.getDeviceProcAddr, device_, "vkGetAndroidHardwareBufferPropertiesANDROID",
                  vk_.getAhbProperties);

    if (!devFnsOk) {
        markDegraded("Failed to resolve required Vulkan device entry points");
        return false;
    }

    vk_.getDeviceQueue(device_, computeQueueFamily_, 0, &computeQueue_);
    return computeQueue_ != VK_NULL_HANDLE;
}

void VulkanPipeline::loadPipelineCacheFromDisk() {
    std::vector<uint8_t> initialData;
    const std::string path = buildPipelineCachePath(config_.cacheDir);
    if (!path.empty()) {
        std::ifstream ifs(path, std::ios::binary);
        if (ifs.is_open()) {
            PipelineCacheFileHeader hdr{};
            if (ifs.read(reinterpret_cast<char*>(&hdr), sizeof(hdr))) {
                const bool matchesDevice =
                    (hdr.magic == kPipelineCacheHeaderMagic) &&
                    (hdr.version == kPipelineCacheHeaderVersion) &&
                    (hdr.vendorId == deviceProps_.vendorID) &&
                    (hdr.deviceId == deviceProps_.deviceID) &&
                    (std::memcmp(hdr.pipelineCacheUuid, deviceProps_.pipelineCacheUUID,
                                 VK_UUID_SIZE) == 0) &&
                    (hdr.payloadBytes > 0U && hdr.payloadBytes <= (32U * 1024U * 1024U));
                if (matchesDevice) {
                    initialData.resize(hdr.payloadBytes);
                    if (ifs.read(reinterpret_cast<char*>(initialData.data()),
                                 static_cast<std::streamsize>(hdr.payloadBytes))) {
                        pipelineCacheLoaded_ = true;
                    } else {
                        initialData.clear();
                    }
                }
            }
        }
    }

    VkPipelineCacheCreateInfo cacheInfo{};
    cacheInfo.sType = VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO;
    cacheInfo.initialDataSize = initialData.size();
    cacheInfo.pInitialData = initialData.empty() ? nullptr : initialData.data();

    if (vk_.createPipelineCache(device_, &cacheInfo, nullptr, &pipelineCache_) != VK_SUCCESS) {
        pipelineCache_ = VK_NULL_HANDLE;
        pipelineCacheLoaded_ = false;
    }
}

void VulkanPipeline::savePipelineCacheToDisk() {
    if (device_ == VK_NULL_HANDLE || pipelineCache_ == VK_NULL_HANDLE ||
        vk_.getPipelineCacheData == nullptr) {
        return;
    }
    const std::string path = buildPipelineCachePath(config_.cacheDir);
    if (path.empty()) {
        return;
    }

    std::size_t dataSize = 0;
    if (vk_.getPipelineCacheData(device_, pipelineCache_, &dataSize, nullptr) != VK_SUCCESS ||
        dataSize == 0U || dataSize > (32U * 1024U * 1024U)) {
        return;
    }
    std::vector<uint8_t> bytes(dataSize);
    if (vk_.getPipelineCacheData(device_, pipelineCache_, &dataSize, bytes.data()) != VK_SUCCESS) {
        return;
    }

    PipelineCacheFileHeader hdr{};
    hdr.magic = kPipelineCacheHeaderMagic;
    hdr.version = kPipelineCacheHeaderVersion;
    hdr.vendorId = deviceProps_.vendorID;
    hdr.deviceId = deviceProps_.deviceID;
    std::memcpy(hdr.pipelineCacheUuid, deviceProps_.pipelineCacheUUID, VK_UUID_SIZE);
    hdr.payloadBytes = static_cast<uint32_t>(dataSize);

    std::ofstream ofs(path, std::ios::binary | std::ios::trunc);
    if (ofs.is_open()) {
        ofs.write(reinterpret_cast<const char*>(&hdr), sizeof(hdr));
        ofs.write(reinterpret_cast<const char*>(bytes.data()),
                  static_cast<std::streamsize>(dataSize));
    }
}

bool VulkanPipeline::createDescriptorAndSamplerResources() {
    VkSamplerCreateInfo samplerInfo{};
    samplerInfo.sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO;
    samplerInfo.magFilter = VK_FILTER_LINEAR;
    samplerInfo.minFilter = VK_FILTER_LINEAR;
    samplerInfo.mipmapMode = VK_SAMPLER_MIPMAP_MODE_NEAREST;
    samplerInfo.addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    samplerInfo.addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    samplerInfo.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    samplerInfo.maxLod = 1.0f;
    if (vk_.createSampler(device_, &samplerInfo, nullptr, &linearSampler_) != VK_SUCCESS) {
        markDegraded("vkCreateSampler failed");
        return false;
    }

    VkDescriptorSetLayoutBinding bindings[3]{};
    bindings[0].binding = 0;
    bindings[0].descriptorType = VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
    bindings[0].descriptorCount = 1;
    bindings[0].stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;

    bindings[1].binding = 1;
    bindings[1].descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    bindings[1].descriptorCount = 1;
    bindings[1].stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;

    bindings[2].binding = 2;
    bindings[2].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_IMAGE;
    bindings[2].descriptorCount = 1;
    bindings[2].stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;

    VkDescriptorSetLayoutCreateInfo dslInfo{};
    dslInfo.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
    dslInfo.bindingCount = 3;
    dslInfo.pBindings = bindings;
    if (vk_.createDescriptorSetLayout(device_, &dslInfo, nullptr, &descriptorSetLayout_) !=
        VK_SUCCESS) {
        markDegraded("vkCreateDescriptorSetLayout failed");
        return false;
    }

    VkPipelineLayoutCreateInfo plInfo{};
    plInfo.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
    plInfo.setLayoutCount = 1;
    plInfo.pSetLayouts = &descriptorSetLayout_;
    if (vk_.createPipelineLayout(device_, &plInfo, nullptr, &pipelineLayout_) != VK_SUCCESS) {
        markDegraded("vkCreatePipelineLayout failed");
        return false;
    }

    VkDescriptorPoolSize poolSizes[3]{};
    poolSizes[0].type = VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
    poolSizes[0].descriptorCount = kFramesInFlight;
    poolSizes[1].type = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    poolSizes[1].descriptorCount = kFramesInFlight;
    poolSizes[2].type = VK_DESCRIPTOR_TYPE_STORAGE_IMAGE;
    poolSizes[2].descriptorCount = kFramesInFlight;

    VkDescriptorPoolCreateInfo poolInfo{};
    poolInfo.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO;
    poolInfo.maxSets = kFramesInFlight;
    poolInfo.poolSizeCount = 3;
    poolInfo.pPoolSizes = poolSizes;
    if (vk_.createDescriptorPool(device_, &poolInfo, nullptr, &descriptorPool_) != VK_SUCCESS) {
        markDegraded("vkCreateDescriptorPool failed");
        return false;
    }

    return true;
}

bool VulkanPipeline::createRingResources() {
    VkCommandPoolCreateInfo cpInfo{};
    cpInfo.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
    cpInfo.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    cpInfo.queueFamilyIndex = computeQueueFamily_;
    if (vk_.createCommandPool(device_, &cpInfo, nullptr, &commandPool_) != VK_SUCCESS) {
        markDegraded("vkCreateCommandPool failed");
        return false;
    }

    VkCommandBufferAllocateInfo cbAlloc{};
    cbAlloc.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
    cbAlloc.commandPool = commandPool_;
    cbAlloc.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cbAlloc.commandBufferCount = kFramesInFlight;
    std::array<VkCommandBuffer, kFramesInFlight> cmds{};
    if (vk_.allocateCommandBuffers(device_, &cbAlloc, cmds.data()) != VK_SUCCESS) {
        markDegraded("vkAllocateCommandBuffers failed");
        return false;
    }

    std::array<VkDescriptorSetLayout, kFramesInFlight> layouts{};
    layouts.fill(descriptorSetLayout_);
    VkDescriptorSetAllocateInfo dsAlloc{};
    dsAlloc.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
    dsAlloc.descriptorPool = descriptorPool_;
    dsAlloc.descriptorSetCount = kFramesInFlight;
    dsAlloc.pSetLayouts = layouts.data();
    std::array<VkDescriptorSet, kFramesInFlight> sets{};
    if (vk_.allocateDescriptorSets(device_, &dsAlloc, sets.data()) != VK_SUCCESS) {
        markDegraded("vkAllocateDescriptorSets failed");
        return false;
    }

    for (uint32_t i = 0; i < kFramesInFlight; ++i) {
        FrameRingSlot& slot = ring_[i];
        slot.cmdBuffer = cmds[i];
        slot.descriptorSet = sets[i];

        VkFenceCreateInfo fenceInfo{};
        fenceInfo.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
        fenceInfo.flags = VK_FENCE_CREATE_SIGNALED_BIT;
        if (vk_.createFence(device_, &fenceInfo, nullptr, &slot.inFlightFence) != VK_SUCCESS) {
            markDegraded("vkCreateFence failed");
            return false;
        }

        VkSemaphoreCreateInfo semInfo{};
        semInfo.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO;
        if (vk_.createSemaphore(device_, &semInfo, nullptr, &slot.computeDoneSem) != VK_SUCCESS) {
            markDegraded("vkCreateSemaphore failed");
            return false;
        }

        VkBufferCreateInfo bufInfo{};
        bufInfo.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
        bufInfo.size = sizeof(SrUniformPayload);
        bufInfo.usage = VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT;
        bufInfo.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        if (vk_.createBuffer(device_, &bufInfo, nullptr, &slot.uniformBuffer) != VK_SUCCESS) {
            markDegraded("vkCreateBuffer (UBO) failed");
            return false;
        }

        VkMemoryRequirements req{};
        vk_.getBufferMemoryRequirements(device_, slot.uniformBuffer, &req);
        const uint32_t memType = findMemoryTypeIndex(
            req.memoryTypeBits,
            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
            VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        if (memType == std::numeric_limits<uint32_t>::max()) {
            markDegraded("No HOST_VISIBLE memory type available for UBO");
            return false;
        }

        VkMemoryAllocateInfo allocInfo{};
        allocInfo.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
        allocInfo.allocationSize = req.size;
        allocInfo.memoryTypeIndex = memType;
        if (vk_.allocateMemory(device_, &allocInfo, nullptr, &slot.uniformMemory) != VK_SUCCESS ||
            vk_.bindBufferMemory(device_, slot.uniformBuffer, slot.uniformMemory, 0) !=
                VK_SUCCESS ||
            vk_.mapMemory(device_, slot.uniformMemory, 0, sizeof(SrUniformPayload), 0,
                          &slot.uniformMapped) != VK_SUCCESS) {
            markDegraded("Failed to allocate/map Vulkan UBO ring memory");
            return false;
        }

        VkDescriptorBufferInfo dbInfo{};
        dbInfo.buffer = slot.uniformBuffer;
        dbInfo.offset = 0;
        dbInfo.range = sizeof(SrUniformPayload);
        VkWriteDescriptorSet write{};
        write.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
        write.dstSet = slot.descriptorSet;
        write.dstBinding = 0;
        write.descriptorCount = 1;
        write.descriptorType = VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
        write.pBufferInfo = &dbInfo;
        vk_.updateDescriptorSets(device_, 1, &write, 0, nullptr);
    }

    return true;
}

bool VulkanPipeline::createIntermediateImage(int32_t width, int32_t height) {
    destroyIntermediateImage();

    // Prefer signed R16G16B16A16_SFLOAT for Anime4K CReLU / FSR 1.0 EASU->RCAS precision.
    intermediateFormat_ = storageImageExtendedFormats_ ? VK_FORMAT_R16G16B16A16_SFLOAT
                                                       : VK_FORMAT_R8G8B8A8_UNORM;

    VkImageCreateInfo imgInfo{};
    imgInfo.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
    imgInfo.imageType = VK_IMAGE_TYPE_2D;
    imgInfo.format = intermediateFormat_;
    imgInfo.extent.width = static_cast<uint32_t>(width);
    imgInfo.extent.height = static_cast<uint32_t>(height);
    imgInfo.extent.depth = 1;
    imgInfo.mipLevels = 1;
    imgInfo.arrayLayers = 1;
    imgInfo.samples = VK_SAMPLE_COUNT_1_BIT;
    imgInfo.tiling = VK_IMAGE_TILING_OPTIMAL;
    imgInfo.usage = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT |
                    VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    imgInfo.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    imgInfo.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;

    if (vk_.createImage(device_, &imgInfo, nullptr, &intermediateImage_) != VK_SUCCESS) {
        markDegraded("Failed to create Vulkan intermediate image");
        return false;
    }

    VkMemoryRequirements req{};
    vk_.getImageMemoryRequirements(device_, intermediateImage_, &req);
    const uint32_t memType =
        findMemoryTypeIndex(req.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, 0);
    if (memType == std::numeric_limits<uint32_t>::max()) {
        markDegraded("No DEVICE_LOCAL/UMA memory type for intermediate image");
        return false;
    }

    VkMemoryAllocateInfo allocInfo{};
    allocInfo.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    allocInfo.allocationSize = req.size;
    allocInfo.memoryTypeIndex = memType;
    if (vk_.allocateMemory(device_, &allocInfo, nullptr, &intermediateMemory_) != VK_SUCCESS ||
        vk_.bindImageMemory(device_, intermediateImage_, intermediateMemory_, 0) != VK_SUCCESS) {
        markDegraded("Failed to allocate/bind Vulkan intermediate image memory");
        return false;
    }

    VkImageViewCreateInfo viewInfo{};
    viewInfo.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
    viewInfo.image = intermediateImage_;
    viewInfo.viewType = VK_IMAGE_VIEW_TYPE_2D;
    viewInfo.format = intermediateFormat_;
    viewInfo.subresourceRange.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
    viewInfo.subresourceRange.levelCount = 1;
    viewInfo.subresourceRange.layerCount = 1;
    if (vk_.createImageView(device_, &viewInfo, nullptr, &intermediateView_) != VK_SUCCESS) {
        markDegraded("Failed to create Vulkan intermediate image view");
        return false;
    }

    intermediateWidth_ = width;
    intermediateHeight_ = height;
    return true;
}

void VulkanPipeline::destroyIntermediateImage() {
    if (device_ == VK_NULL_HANDLE) {
        return;
    }
    if (intermediateView_ != VK_NULL_HANDLE) {
        vk_.destroyImageView(device_, intermediateView_, nullptr);
        intermediateView_ = VK_NULL_HANDLE;
    }
    if (intermediateImage_ != VK_NULL_HANDLE) {
        vk_.destroyImage(device_, intermediateImage_, nullptr);
        intermediateImage_ = VK_NULL_HANDLE;
    }
    if (intermediateMemory_ != VK_NULL_HANDLE) {
        vk_.freeMemory(device_, intermediateMemory_, nullptr);
        intermediateMemory_ = VK_NULL_HANDLE;
    }
    intermediateWidth_ = 0;
    intermediateHeight_ = 0;
}

uint32_t VulkanPipeline::findMemoryTypeIndex(uint32_t typeFilter, VkMemoryPropertyFlags required,
                                             VkMemoryPropertyFlags preferred) const {
    // First pass: exact required + preferred match.
    for (uint32_t i = 0; i < memProps_.memoryTypeCount; ++i) {
        if ((typeFilter & (1U << i)) != 0U) {
            const VkMemoryPropertyFlags flags = memProps_.memoryTypes[i].propertyFlags;
            if ((flags & (required | preferred)) == (required | preferred)) {
                return i;
            }
        }
    }
    // Second pass: required match (Android UMA heaps often combine DEVICE_LOCAL | HOST_VISIBLE).
    for (uint32_t i = 0; i < memProps_.memoryTypeCount; ++i) {
        if ((typeFilter & (1U << i)) != 0U) {
            const VkMemoryPropertyFlags flags = memProps_.memoryTypes[i].propertyFlags;
            if ((flags & required) == required) {
                return i;
            }
        }
    }
    // Third pass: UMA fallback - any compatible heap bit.
    for (uint32_t i = 0; i < memProps_.memoryTypeCount; ++i) {
        if ((typeFilter & (1U << i)) != 0U) {
            return i;
        }
    }
    return std::numeric_limits<uint32_t>::max();
}

bool VulkanPipeline::loadComputeSpirv(const uint32_t* spirvWords, std::size_t wordCount) {
    if (!initialized_ || spirvWords == nullptr || wordCount == 0U) {
        return false;
    }

    VkShaderModuleCreateInfo smInfo{};
    smInfo.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
    smInfo.codeSize = wordCount * sizeof(uint32_t);
    smInfo.pCode = spirvWords;

    VkShaderModule shaderModule = VK_NULL_HANDLE;
    if (vk_.createShaderModule(device_, &smInfo, nullptr, &shaderModule) != VK_SUCCESS) {
        lastError_ = "vkCreateShaderModule failed";
        return false;
    }

    VkComputePipelineCreateInfo pipeInfo{};
    pipeInfo.sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO;
    pipeInfo.stage.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    pipeInfo.stage.stage = VK_SHADER_STAGE_COMPUTE_BIT;
    pipeInfo.stage.module = shaderModule;
    pipeInfo.stage.pName = "main";
    pipeInfo.layout = pipelineLayout_;

    VkPipeline newPipe = VK_NULL_HANDLE;
    const VkResult res =
        vk_.createComputePipelines(device_, pipelineCache_, 1, &pipeInfo, nullptr, &newPipe);
    vk_.destroyShaderModule(device_, shaderModule, nullptr);
    if (res != VK_SUCCESS || newPipe == VK_NULL_HANDLE) {
        std::ostringstream oss;
        oss << "vkCreateComputePipelines failed (VkResult=" << static_cast<int>(res) << ")";
        lastError_ = oss.str();
        return false;
    }

    vk_.deviceWaitIdle(device_);
    if (computePipeline_ != VK_NULL_HANDLE) {
        vk_.destroyPipeline(device_, computePipeline_, nullptr);
    }
    computePipeline_ = newPipe;
    savePipelineCacheToDisk();
    return true;
}

bool VulkanPipeline::importAhb(AHardwareBuffer* ahb, VkImageUsageFlags usage,
                               ImportedAhbImage& outImported) {
    if (ahb == nullptr || device_ == VK_NULL_HANDLE || vk_.getAhbProperties == nullptr) {
        return false;
    }

    AHardwareBuffer_Desc desc{};
    AHardwareBuffer_describe(ahb, &desc);
    if (desc.width == 0U || desc.height == 0U) {
        return false;
    }

    VkAndroidHardwareBufferFormatPropertiesANDROID fmtProps{};
    fmtProps.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID;

    VkAndroidHardwareBufferPropertiesANDROID ahbProps{};
    ahbProps.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID;
    ahbProps.pNext = &fmtProps;

    const VkResult propRes = vk_.getAhbProperties(device_, ahb, &ahbProps);
    if (propRes != VK_SUCCESS) {
        std::ostringstream oss;
        oss << "vkGetAndroidHardwareBufferPropertiesANDROID failed (VkResult="
            << static_cast<int>(propRes) << ")";
        lastError_ = oss.str();
        return false;
    }

    VkFormat vkFormat =
        (fmtProps.format != VK_FORMAT_UNDEFINED) ? fmtProps.format : mapAhbFormatFallback(desc.format);
    if (vkFormat == VK_FORMAT_UNDEFINED) {
        lastError_ = "Unsupported AHardwareBuffer format for direct Vulkan RGBA import";
        return false;
    }

    VkExternalMemoryImageCreateInfo extImgInfo{};
    extImgInfo.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO;
    extImgInfo.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;

    VkImageCreateInfo imgInfo{};
    imgInfo.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
    imgInfo.pNext = &extImgInfo;
    imgInfo.imageType = VK_IMAGE_TYPE_2D;
    imgInfo.format = vkFormat;
    imgInfo.extent.width = desc.width;
    imgInfo.extent.height = desc.height;
    imgInfo.extent.depth = 1;
    imgInfo.mipLevels = 1;
    imgInfo.arrayLayers = std::max(1U, desc.layers);
    imgInfo.samples = VK_SAMPLE_COUNT_1_BIT;
    imgInfo.tiling = VK_IMAGE_TILING_OPTIMAL;
    imgInfo.usage = usage;
    imgInfo.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    imgInfo.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;

    VkImage image = VK_NULL_HANDLE;
    if (vk_.createImage(device_, &imgInfo, nullptr, &image) != VK_SUCCESS) {
        lastError_ = "vkCreateImage for AHB import failed";
        return false;
    }

    const uint32_t memType =
        findMemoryTypeIndex(ahbProps.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, 0);
    if (memType == std::numeric_limits<uint32_t>::max()) {
        vk_.destroyImage(device_, image, nullptr);
        lastError_ = "No compatible Vulkan memory type for AHB import";
        return false;
    }

    VkImportAndroidHardwareBufferInfoANDROID importInfo{};
    importInfo.sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID;
    importInfo.buffer = ahb;

    VkMemoryDedicatedAllocateInfo dedicatedInfo{};
    dedicatedInfo.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
    dedicatedInfo.pNext = &importInfo;
    dedicatedInfo.image = image;

    VkMemoryAllocateInfo allocInfo{};
    allocInfo.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    allocInfo.pNext = &dedicatedInfo;
    allocInfo.allocationSize = ahbProps.allocationSize;
    allocInfo.memoryTypeIndex = memType;

    VkDeviceMemory memory = VK_NULL_HANDLE;
    if (vk_.allocateMemory(device_, &allocInfo, nullptr, &memory) != VK_SUCCESS) {
        vk_.destroyImage(device_, image, nullptr);
        lastError_ = "vkAllocateMemory (VkImportAndroidHardwareBufferInfoANDROID) failed";
        return false;
    }

    if (vk_.bindImageMemory(device_, image, memory, 0) != VK_SUCCESS) {
        vk_.freeMemory(device_, memory, nullptr);
        vk_.destroyImage(device_, image, nullptr);
        lastError_ = "vkBindImageMemory for imported AHB failed";
        return false;
    }

    VkImageViewCreateInfo viewInfo{};
    viewInfo.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
    viewInfo.image = image;
    viewInfo.viewType = VK_IMAGE_VIEW_TYPE_2D;
    viewInfo.format = vkFormat;
    viewInfo.subresourceRange.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
    viewInfo.subresourceRange.levelCount = 1;
    viewInfo.subresourceRange.layerCount = 1;

    VkImageView view = VK_NULL_HANDLE;
    if (vk_.createImageView(device_, &viewInfo, nullptr, &view) != VK_SUCCESS) {
        vk_.freeMemory(device_, memory, nullptr);
        vk_.destroyImage(device_, image, nullptr);
        lastError_ = "vkCreateImageView for imported AHB failed";
        return false;
    }

    outImported.retainedAhb = ahb;
    outImported.width = desc.width;
    outImported.height = desc.height;
    outImported.stride = desc.stride;
    outImported.ahbFormat = desc.format;
    outImported.ahbUsage = desc.usage;
    outImported.vkFormat = vkFormat;
    outImported.vkUsage = usage;
    outImported.image = image;
    outImported.memory = memory;
    outImported.view = view;
    return true;
}

void VulkanPipeline::destroyImportedAhb(ImportedAhbImage& entry) {
    if (device_ != VK_NULL_HANDLE) {
        if (entry.view != VK_NULL_HANDLE) {
            vk_.destroyImageView(device_, entry.view, nullptr);
            entry.view = VK_NULL_HANDLE;
        }
        if (entry.image != VK_NULL_HANDLE) {
            vk_.destroyImage(device_, entry.image, nullptr);
            entry.image = VK_NULL_HANDLE;
        }
        if (entry.memory != VK_NULL_HANDLE) {
            vk_.freeMemory(device_, entry.memory, nullptr);
            entry.memory = VK_NULL_HANDLE;
        }
    }
    if (entry.retainedAhb != nullptr && !entry.ephemeral) {
        AHardwareBuffer_release(entry.retainedAhb);
    }
    entry.retainedAhb = nullptr;
}

VulkanPipeline::ImportedAhbImage* VulkanPipeline::acquireAhbCached(
    AHardwareBuffer* ahb, VkImageUsageFlags usage, ImportedAhbImage& ephemeralStorage) {
    AHardwareBuffer_Desc desc{};
    AHardwareBuffer_describe(ahb, &desc);

    uint64_t ahbId = 0;
    const bool hasStableId = (ahbGetIdFn_ != nullptr) && (ahbGetIdFn_(ahb, &ahbId) == 0);

    if (!hasStableId) {
        // API 28-30: Never key cache by raw AHardwareBuffer* pointer (Android recycles addresses).
        ++ahbCacheMisses_;
        ephemeralStorage = ImportedAhbImage{};
        ephemeralStorage.ephemeral = true;
        if (!importAhb(ahb, usage, ephemeralStorage)) {
            return nullptr;
        }
        return &ephemeralStorage;
    }

    // Include usage bits in the cache lookup key so input (sampled) vs output (storage) never alias.
    const uint64_t lookupKey = ahbId ^ (static_cast<uint64_t>(usage) << 48U);
    auto it = ahbCache_.find(lookupKey);
    if (it != ahbCache_.end()) {
        ImportedAhbImage& cached = it->second;
        if (cached.width == desc.width && cached.height == desc.height &&
            cached.stride == desc.stride && cached.ahbFormat == desc.format &&
            cached.ahbUsage == desc.usage && cached.vkUsage == usage) {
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

    ImportedAhbImage fresh{};
    fresh.ahbId = ahbId;
    fresh.ephemeral = false;
    if (!importAhb(ahb, usage, fresh)) {
        return nullptr;
    }
    AHardwareBuffer_acquire(ahb);
    fresh.lastUsedTick = ++cacheTick_;
    auto [inserted, ok] = ahbCache_.emplace(lookupKey, fresh);
    (void)ok;
    return &inserted->second;
}

void VulkanPipeline::evictAllAhbCache() {
    for (auto& kv : ahbCache_) {
        destroyImportedAhb(kv.second);
    }
    ahbCache_.clear();
}

void VulkanPipeline::writeUniformPayload(void* mapped, int32_t srcW, int32_t srcH, int32_t dstW,
                                         int32_t dstH) const {
    if (mapped == nullptr) {
        return;
    }
    SrUniformPayload payload{};
    payload.dims[0] = static_cast<float>(srcW);
    payload.dims[1] = static_cast<float>(srcH);
    payload.dims[2] = static_cast<float>(dstW);
    payload.dims[3] = static_cast<float>(dstH);
    payload.params[2] = config_.denoise ? 1.0f : 0.0f;
    payload.params[3] = static_cast<float>(static_cast<int32_t>(config_.algorithm));

    if (config_.algorithm == SrAlgorithm::kFsr1) {
        const Fsr1EasuConstants easu = computeFsr1EasuConstants(
            static_cast<float>(srcW), static_cast<float>(srcH),
            static_cast<float>(srcW), static_cast<float>(srcH),
            static_cast<float>(dstW), static_cast<float>(dstH));
        const Fsr1RcasConstants rcas =
            computeFsr1RcasConstants(uiSharpnessToRcasStops(config_.sharpness));
        std::memcpy(payload.con0, easu.con0.data(), sizeof(payload.con0));
        std::memcpy(payload.con1, easu.con1.data(), sizeof(payload.con1));
        std::memcpy(payload.con2, easu.con2.data(), sizeof(payload.con2));
        std::memcpy(payload.con3, easu.con3.data(), sizeof(payload.con3));
        payload.params[0] = rcas.linearSharpness;
        payload.params[1] = rcas.rcasLimit;
    } else if (config_.algorithm == SrAlgorithm::kCas) {
        const CasConstants cas = computeCasConstants(
            static_cast<float>(srcW), static_cast<float>(srcH),
            static_cast<float>(dstW), static_cast<float>(dstH), config_.sharpness);
        std::memcpy(payload.con0, cas.const0.data(), sizeof(payload.con0));
        std::memcpy(payload.con1, cas.const1.data(), sizeof(payload.con1));
        payload.params[0] = cas.sharpnessPeak;
        payload.params[1] = cas.areaScaleRatio;
    } else {
        payload.con0[0] = static_cast<float>(srcW) / static_cast<float>(std::max(1, dstW));
        payload.con0[1] = static_cast<float>(srcH) / static_cast<float>(std::max(1, dstH));
        payload.params[0] = 0.15f + 0.45f * std::max(0.0f, std::min(1.0f, config_.sharpness));
        payload.params[1] = kFsrRcasLimit;
    }

    std::memcpy(mapped, &payload, sizeof(payload));
}

bool VulkanPipeline::updateConfig(const VulkanPipelineConfig& config) {
    config_ = config;
    if (!initialized_) {
        return false;
    }
    if (config_.dstWidth != intermediateWidth_ || config_.dstHeight != intermediateHeight_) {
        vk_.deviceWaitIdle(device_);
        return createIntermediateImage(std::max(16, config_.dstWidth),
                                       std::max(16, config_.dstHeight));
    }
    return true;
}

bool VulkanPipeline::processHardwareBuffer(AHardwareBuffer* inAhb, AHardwareBuffer* outAhb,
                                           int64_t timestampNs) {
    (void)timestampNs;
    if (!initialized_ || degradedToGles_ || inAhb == nullptr || outAhb == nullptr) {
        return false;
    }

    const auto t0 = std::chrono::steady_clock::now();
    FrameRingSlot& slot = ring_[currentSlot_];

    VkResult res = vk_.waitForFences(device_, 1, &slot.inFlightFence, VK_TRUE, kFenceWaitTimeoutNs);
    if (res == VK_ERROR_DEVICE_LOST) {
        markDegraded("VK_ERROR_DEVICE_LOST while waiting on Vulkan ring fence");
        return false;
    }
    if (res == VK_TIMEOUT) {
        ++framesDropped_;
        lastError_ = "Vulkan frame ring fence timed out";
        return false;
    }
    if (res != VK_SUCCESS) {
        markDegraded("vkWaitForFences returned fatal error");
        return false;
    }

    ImportedAhbImage ephemeralIn{};
    ImportedAhbImage ephemeralOut{};
    const VkImageUsageFlags inUsage =
        VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
    const VkImageUsageFlags outUsage =
        (computePipeline_ != VK_NULL_HANDLE ? VK_IMAGE_USAGE_STORAGE_BIT : 0U) |
        VK_IMAGE_USAGE_TRANSFER_DST_BIT;

    ImportedAhbImage* inImg = acquireAhbCached(inAhb, inUsage, ephemeralIn);
    ImportedAhbImage* outImg = acquireAhbCached(outAhb, outUsage, ephemeralOut);
    if (inImg == nullptr || outImg == nullptr) {
        if (ephemeralIn.ephemeral) {
            destroyImportedAhb(ephemeralIn);
        }
        if (ephemeralOut.ephemeral) {
            destroyImportedAhb(ephemeralOut);
        }
        ++framesDropped_;
        return false;
    }

    writeUniformPayload(slot.uniformMapped, static_cast<int32_t>(inImg->width),
                        static_cast<int32_t>(inImg->height), static_cast<int32_t>(outImg->width),
                        static_cast<int32_t>(outImg->height));

    if (computePipeline_ != VK_NULL_HANDLE) {
        VkDescriptorImageInfo srcDesc{};
        srcDesc.sampler = linearSampler_;
        srcDesc.imageView = inImg->view;
        srcDesc.imageLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;

        VkDescriptorImageInfo dstDesc{};
        dstDesc.imageView = outImg->view;
        dstDesc.imageLayout = VK_IMAGE_LAYOUT_GENERAL;

        VkWriteDescriptorSet writes[2]{};
        writes[0].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
        writes[0].dstSet = slot.descriptorSet;
        writes[0].dstBinding = 1;
        writes[0].descriptorCount = 1;
        writes[0].descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        writes[0].pImageInfo = &srcDesc;

        writes[1].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
        writes[1].dstSet = slot.descriptorSet;
        writes[1].dstBinding = 2;
        writes[1].descriptorCount = 1;
        writes[1].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_IMAGE;
        writes[1].pImageInfo = &dstDesc;

        vk_.updateDescriptorSets(device_, 2, writes, 0, nullptr);
    }

    vk_.resetFences(device_, 1, &slot.inFlightFence);
    vk_.resetCommandBuffer(slot.cmdBuffer, 0);

    VkCommandBufferBeginInfo beginInfo{};
    beginInfo.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
    beginInfo.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    if (vk_.beginCommandBuffer(slot.cmdBuffer, &beginInfo) != VK_SUCCESS) {
        markDegraded("vkBeginCommandBuffer failed");
        return false;
    }

    // Acquire input and output AHB images from VK_QUEUE_FAMILY_EXTERNAL.
    VkImageMemoryBarrier acquireBarriers[2]{};
    acquireBarriers[0].sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    acquireBarriers[0].srcAccessMask = 0;
    acquireBarriers[0].dstAccessMask =
        (computePipeline_ != VK_NULL_HANDLE) ? VK_ACCESS_SHADER_READ_BIT : VK_ACCESS_TRANSFER_READ_BIT;
    acquireBarriers[0].oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    acquireBarriers[0].newLayout = (computePipeline_ != VK_NULL_HANDLE)
                                       ? VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL
                                       : VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
    acquireBarriers[0].srcQueueFamilyIndex = VK_QUEUE_FAMILY_EXTERNAL;
    acquireBarriers[0].dstQueueFamilyIndex = computeQueueFamily_;
    acquireBarriers[0].image = inImg->image;
    acquireBarriers[0].subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};

    acquireBarriers[1].sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    acquireBarriers[1].srcAccessMask = 0;
    acquireBarriers[1].dstAccessMask =
        (computePipeline_ != VK_NULL_HANDLE) ? VK_ACCESS_SHADER_WRITE_BIT : VK_ACCESS_TRANSFER_WRITE_BIT;
    acquireBarriers[1].oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    acquireBarriers[1].newLayout = (computePipeline_ != VK_NULL_HANDLE)
                                       ? VK_IMAGE_LAYOUT_GENERAL
                                       : VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    acquireBarriers[1].srcQueueFamilyIndex = VK_QUEUE_FAMILY_EXTERNAL;
    acquireBarriers[1].dstQueueFamilyIndex = computeQueueFamily_;
    acquireBarriers[1].image = outImg->image;
    acquireBarriers[1].subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};

    const VkPipelineStageFlags workStage = (computePipeline_ != VK_NULL_HANDLE)
                                               ? VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT
                                               : VK_PIPELINE_STAGE_TRANSFER_BIT;
    vk_.cmdPipelineBarrier(slot.cmdBuffer, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, workStage, 0, 0,
                           nullptr, 0, nullptr, 2, acquireBarriers);

    if (computePipeline_ != VK_NULL_HANDLE) {
        vk_.cmdBindPipeline(slot.cmdBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, computePipeline_);
        vk_.cmdBindDescriptorSets(slot.cmdBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout_,
                                  0, 1, &slot.descriptorSet, 0, nullptr);
        const uint32_t groupsX = (outImg->width + 7U) / 8U;
        const uint32_t groupsY = (outImg->height + 7U) / 8U;
        vk_.cmdDispatch(slot.cmdBuffer, groupsX, groupsY, 1U);
    } else {
        // Hardware zero-copy GPU blit when no runtime SPIR-V compute blob has been bound yet.
        VkImageBlit region{};
        region.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        region.srcOffsets[0] = {0, 0, 0};
        region.srcOffsets[1] = {static_cast<int32_t>(inImg->width),
                                static_cast<int32_t>(inImg->height), 1};
        region.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        region.dstOffsets[0] = {0, 0, 0};
        region.dstOffsets[1] = {static_cast<int32_t>(outImg->width),
                                static_cast<int32_t>(outImg->height), 1};
        vk_.cmdBlitImage(slot.cmdBuffer, inImg->image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                         outImg->image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region,
                         VK_FILTER_LINEAR);
    }

    // Release output AHB back to VK_QUEUE_FAMILY_EXTERNAL for zero-copy consumer presentation.
    VkImageMemoryBarrier releaseBarrier{};
    releaseBarrier.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    releaseBarrier.srcAccessMask =
        (computePipeline_ != VK_NULL_HANDLE) ? VK_ACCESS_SHADER_WRITE_BIT : VK_ACCESS_TRANSFER_WRITE_BIT;
    releaseBarrier.dstAccessMask = 0;
    releaseBarrier.oldLayout = acquireBarriers[1].newLayout;
    releaseBarrier.newLayout = VK_IMAGE_LAYOUT_GENERAL;
    releaseBarrier.srcQueueFamilyIndex = computeQueueFamily_;
    releaseBarrier.dstQueueFamilyIndex = VK_QUEUE_FAMILY_EXTERNAL;
    releaseBarrier.image = outImg->image;
    releaseBarrier.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};

    vk_.cmdPipelineBarrier(slot.cmdBuffer, workStage, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, 0, 0,
                           nullptr, 0, nullptr, 1, &releaseBarrier);

    if (vk_.endCommandBuffer(slot.cmdBuffer) != VK_SUCCESS) {
        markDegraded("vkEndCommandBuffer failed");
        return false;
    }

    VkSubmitInfo submitInfo{};
    submitInfo.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    submitInfo.commandBufferCount = 1;
    submitInfo.pCommandBuffers = &slot.cmdBuffer;

    res = vk_.queueSubmit(computeQueue_, 1, &submitInfo, slot.inFlightFence);
    if (res == VK_ERROR_DEVICE_LOST || res == VK_ERROR_OUT_OF_DEVICE_MEMORY) {
        std::ostringstream oss;
        oss << "vkQueueSubmit fatal GPU error (VkResult=" << static_cast<int>(res) << ")";
        markDegraded(oss.str());
        return false;
    }
    if (res != VK_SUCCESS) {
        ++framesDropped_;
        lastError_ = "vkQueueSubmit failed";
        return false;
    }

    // Ephemeral imports on API 28-30 must wait until GPU finishes before destroying views/memory.
    if (ephemeralIn.ephemeral || ephemeralOut.ephemeral) {
        vk_.waitForFences(device_, 1, &slot.inFlightFence, VK_TRUE, kFenceWaitTimeoutNs);
        if (ephemeralIn.ephemeral) {
            destroyImportedAhb(ephemeralIn);
        }
        if (ephemeralOut.ephemeral) {
            destroyImportedAhb(ephemeralOut);
        }
    }

    const auto t1 = std::chrono::steady_clock::now();
    lastFrameTimeMs_ = std::chrono::duration<double, std::milli>(t1 - t0).count();
    totalFrameTimeMs_ += lastFrameTimeMs_;
    ++framesProcessed_;
    currentSlot_ = (currentSlot_ + 1U) % kFramesInFlight;
    return true;
}

void VulkanPipeline::markDegraded(const std::string& reason) {
    lastError_ = reason;
    degradedToGles_ = true;
    __android_log_print(ANDROID_LOG_WARN, kLogTag,
                        "Vulkan pipeline degraded to GLES fallback: %s", reason.c_str());
    release();
}

void VulkanPipeline::release() {
    if (device_ != VK_NULL_HANDLE) {
        if (vk_.deviceWaitIdle != nullptr) {
            vk_.deviceWaitIdle(device_);
        }
        savePipelineCacheToDisk();
        evictAllAhbCache();
        destroyIntermediateImage();

        for (auto& slot : ring_) {
            if (slot.uniformMapped != nullptr && slot.uniformMemory != VK_NULL_HANDLE) {
                vk_.unmapMemory(device_, slot.uniformMemory);
                slot.uniformMapped = nullptr;
            }
            if (slot.uniformBuffer != VK_NULL_HANDLE) {
                vk_.destroyBuffer(device_, slot.uniformBuffer, nullptr);
                slot.uniformBuffer = VK_NULL_HANDLE;
            }
            if (slot.uniformMemory != VK_NULL_HANDLE) {
                vk_.freeMemory(device_, slot.uniformMemory, nullptr);
                slot.uniformMemory = VK_NULL_HANDLE;
            }
            if (slot.inFlightFence != VK_NULL_HANDLE) {
                vk_.destroyFence(device_, slot.inFlightFence, nullptr);
                slot.inFlightFence = VK_NULL_HANDLE;
            }
            if (slot.computeDoneSem != VK_NULL_HANDLE) {
                vk_.destroySemaphore(device_, slot.computeDoneSem, nullptr);
                slot.computeDoneSem = VK_NULL_HANDLE;
            }
            slot.cmdBuffer = VK_NULL_HANDLE;
            slot.descriptorSet = VK_NULL_HANDLE;
        }

        if (computePipeline_ != VK_NULL_HANDLE) {
            vk_.destroyPipeline(device_, computePipeline_, nullptr);
            computePipeline_ = VK_NULL_HANDLE;
        }
        if (pipelineCache_ != VK_NULL_HANDLE) {
            vk_.destroyPipelineCache(device_, pipelineCache_, nullptr);
            pipelineCache_ = VK_NULL_HANDLE;
        }
        if (pipelineLayout_ != VK_NULL_HANDLE) {
            vk_.destroyPipelineLayout(device_, pipelineLayout_, nullptr);
            pipelineLayout_ = VK_NULL_HANDLE;
        }
        if (descriptorSetLayout_ != VK_NULL_HANDLE) {
            vk_.destroyDescriptorSetLayout(device_, descriptorSetLayout_, nullptr);
            descriptorSetLayout_ = VK_NULL_HANDLE;
        }
        if (descriptorPool_ != VK_NULL_HANDLE) {
            vk_.destroyDescriptorPool(device_, descriptorPool_, nullptr);
            descriptorPool_ = VK_NULL_HANDLE;
        }
        if (linearSampler_ != VK_NULL_HANDLE) {
            vk_.destroySampler(device_, linearSampler_, nullptr);
            linearSampler_ = VK_NULL_HANDLE;
        }
        if (commandPool_ != VK_NULL_HANDLE) {
            vk_.destroyCommandPool(device_, commandPool_, nullptr);
            commandPool_ = VK_NULL_HANDLE;
        }

        vk_.destroyDevice(device_, nullptr);
        device_ = VK_NULL_HANDLE;
        computeQueue_ = VK_NULL_HANDLE;
    }

    if (instance_ != VK_NULL_HANDLE && vk_.destroyInstance != nullptr) {
        vk_.destroyInstance(instance_, nullptr);
        instance_ = VK_NULL_HANDLE;
    }
    physicalDevice_ = VK_NULL_HANDLE;

    if (vulkanLib_ != nullptr) {
        dlclose(vulkanLib_);
        vulkanLib_ = nullptr;
    }

    vk_ = DispatchTable{};
    initialized_ = false;
}

VulkanPipelineStats VulkanPipeline::getStats() const {
    VulkanPipelineStats st{};
    st.initialized = initialized_;
    st.degradedToGles = degradedToGles_;
    st.framesProcessed = framesProcessed_;
    st.framesDropped = framesDropped_;
    st.lastFrameTimeMs = lastFrameTimeMs_;
    st.avgFrameTimeMs =
        (framesProcessed_ > 0U) ? (totalFrameTimeMs_ / static_cast<double>(framesProcessed_)) : 0.0;
    st.ahbCacheHits = ahbCacheHits_;
    st.ahbCacheMisses = ahbCacheMisses_;
    st.ahbCacheSize = static_cast<uint32_t>(ahbCache_.size());
    st.pipelineCacheLoaded = pipelineCacheLoaded_;
    st.lastError = lastError_;
    return st;
}

}  // namespace smoothnya::gfx
