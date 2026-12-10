#pragma once

#include "gpu_probe.h"
#include "sr_algorithms.h"

#ifndef VK_USE_PLATFORM_ANDROID_KHR
#define VK_USE_PLATFORM_ANDROID_KHR 1
#endif
#ifndef VK_NO_PROTOTYPES
#define VK_NO_PROTOTYPES 1
#endif

#include <android/hardware_buffer.h>
#include <vulkan/vulkan.h>

#include <array>
#include <cstdint>
#include <string>
#include <unordered_map>
#include <vector>

namespace smoothnya::gfx {

struct VulkanPipelineConfig {
    SrAlgorithm algorithm = SrAlgorithm::kFsr1;
    int32_t srcWidth = 1280;
    int32_t srcHeight = 720;
    int32_t dstWidth = 1920;
    int32_t dstHeight = 1080;
    float sharpness = 0.8f;
    bool denoise = true;
    bool enableFp16 = true;
    std::string cacheDir;
};

struct VulkanPipelineStats {
    bool initialized = false;
    bool degradedToGles = false;
    uint64_t framesProcessed = 0;
    uint64_t framesDropped = 0;
    double lastFrameTimeMs = 0.0;
    double avgFrameTimeMs = 0.0;
    uint64_t ahbCacheHits = 0;
    uint64_t ahbCacheMisses = 0;
    uint32_t ahbCacheSize = 0;
    bool pipelineCacheLoaded = false;
    std::string lastError;
};

struct alignas(16) SrUniformPayload {
    float con0[4];
    float con1[4];
    float con2[4];
    float con3[4];
    float dims[4];    // xy = srcSize, zw = dstSize
    float params[4];  // x = linearSharp/strength, y = rcasLimit, z = denoise, w = algoId
};

class VulkanPipeline {
public:
    static constexpr uint32_t kFramesInFlight = 3;
    static constexpr std::size_t kMaxAhbCacheEntries = 12;

    VulkanPipeline();
    ~VulkanPipeline();

    VulkanPipeline(const VulkanPipeline&) = delete;
    VulkanPipeline& operator=(const VulkanPipeline&) = delete;

    bool init(const VulkanPipelineConfig& config, const GpuProbeResult& probe);
    bool updateConfig(const VulkanPipelineConfig& config);
    bool loadComputeSpirv(const uint32_t* spirvWords, std::size_t wordCount);
    bool processHardwareBuffer(AHardwareBuffer* inAhb, AHardwareBuffer* outAhb,
                               int64_t timestampNs);
    void release();

    bool isInitialized() const { return initialized_; }
    bool isDegradedToGles() const { return degradedToGles_; }
    VulkanPipelineStats getStats() const;

private:
    struct DispatchTable {
        PFN_vkGetInstanceProcAddr getInstanceProcAddr = nullptr;
        PFN_vkGetDeviceProcAddr getDeviceProcAddr = nullptr;
        PFN_vkEnumerateInstanceVersion enumerateInstanceVersion = nullptr;
        PFN_vkCreateInstance createInstance = nullptr;
        PFN_vkDestroyInstance destroyInstance = nullptr;
        PFN_vkEnumeratePhysicalDevices enumeratePhysicalDevices = nullptr;
        PFN_vkGetPhysicalDeviceProperties getPhysicalDeviceProperties = nullptr;
        PFN_vkGetPhysicalDeviceFeatures getPhysicalDeviceFeatures = nullptr;
        PFN_vkGetPhysicalDeviceMemoryProperties getPhysicalDeviceMemoryProperties = nullptr;
        PFN_vkGetPhysicalDeviceQueueFamilyProperties getPhysicalDeviceQueueFamilyProperties = nullptr;
        PFN_vkEnumerateDeviceExtensionProperties enumerateDeviceExtensionProperties = nullptr;
        PFN_vkCreateDevice createDevice = nullptr;
        PFN_vkDestroyDevice destroyDevice = nullptr;
        PFN_vkGetDeviceQueue getDeviceQueue = nullptr;
        PFN_vkDeviceWaitIdle deviceWaitIdle = nullptr;
        PFN_vkCreateCommandPool createCommandPool = nullptr;
        PFN_vkDestroyCommandPool destroyCommandPool = nullptr;
        PFN_vkAllocateCommandBuffers allocateCommandBuffers = nullptr;
        PFN_vkResetCommandBuffer resetCommandBuffer = nullptr;
        PFN_vkBeginCommandBuffer beginCommandBuffer = nullptr;
        PFN_vkEndCommandBuffer endCommandBuffer = nullptr;
        PFN_vkCreateFence createFence = nullptr;
        PFN_vkDestroyFence destroyFence = nullptr;
        PFN_vkWaitForFences waitForFences = nullptr;
        PFN_vkResetFences resetFences = nullptr;
        PFN_vkCreateSemaphore createSemaphore = nullptr;
        PFN_vkDestroySemaphore destroySemaphore = nullptr;
        PFN_vkQueueSubmit queueSubmit = nullptr;
        PFN_vkCreateDescriptorPool createDescriptorPool = nullptr;
        PFN_vkDestroyDescriptorPool destroyDescriptorPool = nullptr;
        PFN_vkCreateDescriptorSetLayout createDescriptorSetLayout = nullptr;
        PFN_vkDestroyDescriptorSetLayout destroyDescriptorSetLayout = nullptr;
        PFN_vkAllocateDescriptorSets allocateDescriptorSets = nullptr;
        PFN_vkUpdateDescriptorSets updateDescriptorSets = nullptr;
        PFN_vkCreatePipelineLayout createPipelineLayout = nullptr;
        PFN_vkDestroyPipelineLayout destroyPipelineLayout = nullptr;
        PFN_vkCreatePipelineCache createPipelineCache = nullptr;
        PFN_vkDestroyPipelineCache destroyPipelineCache = nullptr;
        PFN_vkGetPipelineCacheData getPipelineCacheData = nullptr;
        PFN_vkCreateShaderModule createShaderModule = nullptr;
        PFN_vkDestroyShaderModule destroyShaderModule = nullptr;
        PFN_vkCreateComputePipelines createComputePipelines = nullptr;
        PFN_vkDestroyPipeline destroyPipeline = nullptr;
        PFN_vkCreateSampler createSampler = nullptr;
        PFN_vkDestroySampler destroySampler = nullptr;
        PFN_vkCreateBuffer createBuffer = nullptr;
        PFN_vkDestroyBuffer destroyBuffer = nullptr;
        PFN_vkGetBufferMemoryRequirements getBufferMemoryRequirements = nullptr;
        PFN_vkBindBufferMemory bindBufferMemory = nullptr;
        PFN_vkCreateImage createImage = nullptr;
        PFN_vkDestroyImage destroyImage = nullptr;
        PFN_vkGetImageMemoryRequirements getImageMemoryRequirements = nullptr;
        PFN_vkBindImageMemory bindImageMemory = nullptr;
        PFN_vkCreateImageView createImageView = nullptr;
        PFN_vkDestroyImageView destroyImageView = nullptr;
        PFN_vkAllocateMemory allocateMemory = nullptr;
        PFN_vkFreeMemory freeMemory = nullptr;
        PFN_vkMapMemory mapMemory = nullptr;
        PFN_vkUnmapMemory unmapMemory = nullptr;
        PFN_vkCmdPipelineBarrier cmdPipelineBarrier = nullptr;
        PFN_vkCmdBindPipeline cmdBindPipeline = nullptr;
        PFN_vkCmdBindDescriptorSets cmdBindDescriptorSets = nullptr;
        PFN_vkCmdDispatch cmdDispatch = nullptr;
        PFN_vkCmdBlitImage cmdBlitImage = nullptr;
        PFN_vkGetAndroidHardwareBufferPropertiesANDROID getAhbProperties = nullptr;
    };

    struct FrameRingSlot {
        VkCommandBuffer cmdBuffer = VK_NULL_HANDLE;
        VkFence inFlightFence = VK_NULL_HANDLE;
        VkSemaphore computeDoneSem = VK_NULL_HANDLE;
        VkDescriptorSet descriptorSet = VK_NULL_HANDLE;
        VkBuffer uniformBuffer = VK_NULL_HANDLE;
        VkDeviceMemory uniformMemory = VK_NULL_HANDLE;
        void* uniformMapped = nullptr;
    };

    struct ImportedAhbImage {
        AHardwareBuffer* retainedAhb = nullptr;
        uint64_t ahbId = 0;
        uint32_t width = 0;
        uint32_t height = 0;
        uint32_t stride = 0;
        uint32_t ahbFormat = 0;
        uint64_t ahbUsage = 0;
        VkFormat vkFormat = VK_FORMAT_UNDEFINED;
        VkImageUsageFlags vkUsage = 0;
        VkImage image = VK_NULL_HANDLE;
        VkDeviceMemory memory = VK_NULL_HANDLE;
        VkImageView view = VK_NULL_HANDLE;
        uint64_t lastUsedTick = 0;
        bool ephemeral = false;
    };

    using AhbGetIdFn = int (*)(const AHardwareBuffer*, uint64_t*);

    bool loadVulkanLibrary();
    bool selectPhysicalDeviceAndCreateDevice(const GpuProbeResult& probe);
    bool createRingResources();
    bool createDescriptorAndSamplerResources();
    bool createIntermediateImage(int32_t width, int32_t height);
    void destroyIntermediateImage();
    void loadPipelineCacheFromDisk();
    void savePipelineCacheToDisk();
    uint32_t findMemoryTypeIndex(uint32_t typeFilter, VkMemoryPropertyFlags required,
                                 VkMemoryPropertyFlags preferred) const;
    bool importAhb(AHardwareBuffer* ahb, VkImageUsageFlags usage, ImportedAhbImage& outImported);
    void destroyImportedAhb(ImportedAhbImage& entry);
    ImportedAhbImage* acquireAhbCached(AHardwareBuffer* ahb, VkImageUsageFlags usage,
                                       ImportedAhbImage& ephemeralStorage);
    void evictAllAhbCache();
    void markDegraded(const std::string& reason);
    void writeUniformPayload(void* mapped, int32_t srcW, int32_t srcH, int32_t dstW,
                             int32_t dstH) const;

    void* vulkanLib_ = nullptr;
    AhbGetIdFn ahbGetIdFn_ = nullptr;
    DispatchTable vk_{};

    VkInstance instance_ = VK_NULL_HANDLE;
    VkPhysicalDevice physicalDevice_ = VK_NULL_HANDLE;
    VkPhysicalDeviceProperties deviceProps_{};
    VkPhysicalDeviceMemoryProperties memProps_{};
    VkDevice device_ = VK_NULL_HANDLE;
    VkQueue computeQueue_ = VK_NULL_HANDLE;
    uint32_t computeQueueFamily_ = 0;

    VkCommandPool commandPool_ = VK_NULL_HANDLE;
    VkDescriptorPool descriptorPool_ = VK_NULL_HANDLE;
    VkDescriptorSetLayout descriptorSetLayout_ = VK_NULL_HANDLE;
    VkPipelineLayout pipelineLayout_ = VK_NULL_HANDLE;
    VkPipelineCache pipelineCache_ = VK_NULL_HANDLE;
    VkPipeline computePipeline_ = VK_NULL_HANDLE;
    VkSampler linearSampler_ = VK_NULL_HANDLE;

    std::array<FrameRingSlot, kFramesInFlight> ring_{};
    uint32_t currentSlot_ = 0;

    // Signed RGBA16F intermediate for multi-pass FSR 1.0 / Anime4K CReLU.
    VkImage intermediateImage_ = VK_NULL_HANDLE;
    VkDeviceMemory intermediateMemory_ = VK_NULL_HANDLE;
    VkImageView intermediateView_ = VK_NULL_HANDLE;
    VkFormat intermediateFormat_ = VK_FORMAT_R16G16B16A16_SFLOAT;
    int32_t intermediateWidth_ = 0;
    int32_t intermediateHeight_ = 0;

    std::unordered_map<uint64_t, ImportedAhbImage> ahbCache_;
    uint64_t cacheTick_ = 0;

    VulkanPipelineConfig config_{};
    bool initialized_ = false;
    bool degradedToGles_ = false;
    bool storageImageExtendedFormats_ = false;
    bool pipelineCacheLoaded_ = false;

    uint64_t framesProcessed_ = 0;
    uint64_t framesDropped_ = 0;
    double lastFrameTimeMs_ = 0.0;
    double totalFrameTimeMs_ = 0.0;
    uint64_t ahbCacheHits_ = 0;
    uint64_t ahbCacheMisses_ = 0;
    std::string lastError_;
};

}  // namespace smoothnya::gfx
