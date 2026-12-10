package com.hzlock.coloros.nativegfx;

import java.util.Locale;

/**
 * Immutable snapshot of hardware GPU capabilities probed from native Vulkan 1.1+ and OpenGL ES 3.x.
 */
public final class GpuCapabilities {

    public enum Vendor {
        UNKNOWN(0),
        QUALCOMM_ADRENO(1),
        ARM_MALI(2),
        IMAGINATION_POWERVR(3),
        SAMSUNG_XCLIPSE(4),
        AMD_XCLIPSE(5),
        NVIDIA(6),
        INTEL(7);

        public final int code;

        Vendor(int code) {
            this.code = code;
        }

        public static Vendor fromCode(int code) {
            for (Vendor v : values()) {
                if (v.code == code) {
                    return v;
                }
            }
            return UNKNOWN;
        }
    }

    public enum Backend {
        UNAVAILABLE(0),
        VULKAN_COMPUTE(1),
        GLES_FALLBACK(2);

        public final int code;

        Backend(int code) {
            this.code = code;
        }

        public static Backend fromCode(int code) {
            for (Backend b : values()) {
                if (b.code == code) {
                    return b;
                }
            }
            return UNAVAILABLE;
        }
    }

    public final boolean vulkanLoaderPresent;
    public final boolean vulkanAvailable;
    public final int vulkanApiVersion;
    public final int vulkanMajor;
    public final int vulkanMinor;
    public final int vulkanPatch;
    public final int vendorId;
    public final int deviceId;
    public final int driverVersion;
    public final String deviceName;
    public final Vendor vendor;
    public final int subgroupSize;
    public final int computeQueueCount;
    public final int maxComputeWorkGroupInvocations;
    public final int maxImageDimension2D;
    public final boolean computeQueueAvailable;
    public final boolean shaderFloat16;
    public final boolean ahbExternalMemory;
    public final boolean storageImageExtendedFormats;
    public final boolean vulkanMemoryModel;
    public final boolean synchronization2;

    public final boolean glesAvailable;
    public final int glesMajor;
    public final int glesMinor;
    public final String glesRenderer;
    public final String glesVendor;
    public final boolean eglAndroidImageNativeBuffer;
    public final boolean glesExternalImageEssl3;
    public final boolean glesColorBufferHalfFloat;
    public final boolean glesProgramBinarySupported;

    public final boolean hasMaliWave16Quirk;
    public final boolean disableVulkanMemoryModelQuirk;
    public final Backend recommendedBackend;
    public final String probeError;

    public GpuCapabilities(
            boolean vulkanLoaderPresent,
            boolean vulkanAvailable,
            int vulkanApiVersion,
            int vulkanMajor,
            int vulkanMinor,
            int vulkanPatch,
            int vendorId,
            int deviceId,
            int driverVersion,
            String deviceName,
            Vendor vendor,
            int subgroupSize,
            int computeQueueCount,
            int maxComputeWorkGroupInvocations,
            int maxImageDimension2D,
            boolean computeQueueAvailable,
            boolean shaderFloat16,
            boolean ahbExternalMemory,
            boolean storageImageExtendedFormats,
            boolean vulkanMemoryModel,
            boolean synchronization2,
            boolean glesAvailable,
            int glesMajor,
            int glesMinor,
            String glesRenderer,
            String glesVendor,
            boolean eglAndroidImageNativeBuffer,
            boolean glesExternalImageEssl3,
            boolean glesColorBufferHalfFloat,
            boolean glesProgramBinarySupported,
            boolean hasMaliWave16Quirk,
            boolean disableVulkanMemoryModelQuirk,
            Backend recommendedBackend,
            String probeError) {
        this.vulkanLoaderPresent = vulkanLoaderPresent;
        this.vulkanAvailable = vulkanAvailable;
        this.vulkanApiVersion = vulkanApiVersion;
        this.vulkanMajor = vulkanMajor;
        this.vulkanMinor = vulkanMinor;
        this.vulkanPatch = vulkanPatch;
        this.vendorId = vendorId;
        this.deviceId = deviceId;
        this.driverVersion = driverVersion;
        this.deviceName = safeString(deviceName);
        this.vendor = vendor != null ? vendor : Vendor.UNKNOWN;
        this.subgroupSize = Math.max(0, subgroupSize);
        this.computeQueueCount = Math.max(0, computeQueueCount);
        this.maxComputeWorkGroupInvocations = Math.max(0, maxComputeWorkGroupInvocations);
        this.maxImageDimension2D = Math.max(0, maxImageDimension2D);
        this.computeQueueAvailable = computeQueueAvailable;
        this.shaderFloat16 = shaderFloat16;
        this.ahbExternalMemory = ahbExternalMemory;
        this.storageImageExtendedFormats = storageImageExtendedFormats;
        this.vulkanMemoryModel = vulkanMemoryModel;
        this.synchronization2 = synchronization2;
        this.glesAvailable = glesAvailable;
        this.glesMajor = Math.max(0, glesMajor);
        this.glesMinor = Math.max(0, glesMinor);
        this.glesRenderer = safeString(glesRenderer);
        this.glesVendor = safeString(glesVendor);
        this.eglAndroidImageNativeBuffer = eglAndroidImageNativeBuffer;
        this.glesExternalImageEssl3 = glesExternalImageEssl3;
        this.glesColorBufferHalfFloat = glesColorBufferHalfFloat;
        this.glesProgramBinarySupported = glesProgramBinarySupported;
        this.hasMaliWave16Quirk = hasMaliWave16Quirk;
        this.disableVulkanMemoryModelQuirk = disableVulkanMemoryModelQuirk;
        this.recommendedBackend = recommendedBackend != null ? recommendedBackend : Backend.UNAVAILABLE;
        this.probeError = safeString(probeError);
    }

    public static GpuCapabilities unavailable(String reason) {
        return new GpuCapabilities(
                false, false, 0, 0, 0, 0, 0, 0, 0, "", Vendor.UNKNOWN,
                0, 0, 0, 0, false, false, false, false, false, false,
                false, 0, 0, "", "", false, false, false, false,
                false, false, Backend.UNAVAILABLE, safeString(reason));
    }

    public static GpuCapabilities fromNativeArrays(int[] ints, boolean[] flags, String[] strings) {
        if (ints == null || ints.length < 15 || flags == null || flags.length < 15
                || strings == null || strings.length < 4) {
            return unavailable("Malformed native capability payload");
        }
        Vendor classified = Vendor.fromCode(ints[7]);
        if (classified == Vendor.UNKNOWN) {
            classified = classifyVendor(ints[4], strings[0] + " " + strings[1]);
        }
        return new GpuCapabilities(
                flags[0],
                flags[1],
                ints[0],
                ints[1],
                ints[2],
                ints[3],
                ints[4],
                ints[5],
                ints[6],
                strings[0],
                classified,
                ints[8],
                ints[9],
                ints[10],
                ints[11],
                flags[2],
                flags[3],
                flags[4],
                flags[5],
                flags[6],
                flags[7],
                flags[8],
                ints[12],
                ints[13],
                strings[1],
                strings[2],
                flags[9],
                flags[10],
                flags[11],
                flags[12],
                flags[13],
                flags[14],
                Backend.fromCode(ints[14]),
                strings[3]);
    }

    public static Vendor classifyVendor(int vendorId, String rendererName) {
        switch (vendorId) {
            case 0x5143:
                return Vendor.QUALCOMM_ADRENO;
            case 0x13B5:
                return Vendor.ARM_MALI;
            case 0x1010:
                return Vendor.IMAGINATION_POWERVR;
            case 0x144D:
                return Vendor.SAMSUNG_XCLIPSE;
            case 0x1002:
                return Vendor.AMD_XCLIPSE;
            case 0x10DE:
                return Vendor.NVIDIA;
            case 0x8086:
                return Vendor.INTEL;
            default:
                break;
        }
        String lower = safeString(rendererName).toLowerCase(Locale.US);
        if (lower.contains("adreno") || lower.contains("qualcomm")) {
            return Vendor.QUALCOMM_ADRENO;
        }
        if (lower.contains("mali") || lower.contains("immortalis") || lower.contains("arm")) {
            return Vendor.ARM_MALI;
        }
        if (lower.contains("powervr") || lower.contains("imagination")) {
            return Vendor.IMAGINATION_POWERVR;
        }
        if (lower.contains("xclipse") || lower.contains("samsung")) {
            return Vendor.SAMSUNG_XCLIPSE;
        }
        if (lower.contains("amd") || lower.contains("radeon")) {
            return Vendor.AMD_XCLIPSE;
        }
        if (lower.contains("nvidia") || lower.contains("tegra")) {
            return Vendor.NVIDIA;
        }
        if (lower.contains("intel")) {
            return Vendor.INTEL;
        }
        return Vendor.UNKNOWN;
    }

    public boolean supportsVulkanSr() {
        return vulkanAvailable
                && (vulkanMajor > 1 || (vulkanMajor == 1 && vulkanMinor >= 1))
                && computeQueueAvailable
                && ahbExternalMemory;
    }

    public boolean supportsGlesSr() {
        return glesAvailable && glesMajor >= 3 && eglAndroidImageNativeBuffer;
    }

    public boolean supportsAnime4kSignedIntermediate() {
        return (supportsVulkanSr() && storageImageExtendedFormats)
                || (supportsGlesSr() && glesColorBufferHalfFloat);
    }

    private static String safeString(String value) {
        return value != null ? value : "";
    }
}
