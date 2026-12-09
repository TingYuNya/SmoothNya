package com.hzlock.coloros.nativegfx;

/**
 * JNI bridge for SmoothNya native Vulkan / OpenGL ES / AHardwareBuffer graphics pipeline.
 * Safely degrades if the native library cannot be loaded on unsupported ABIs.
 */
public final class NativeGfxBridge {
    private static final boolean LOADED;
    private static final String LOAD_ERROR;

    static {
        boolean ok = false;
        String err = "";
        try {
            System.loadLibrary("smoothnya_gfx");
            ok = true;
        } catch (Throwable t) {
            err = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        LOADED = ok;
        LOAD_ERROR = err;
    }

    private NativeGfxBridge() {}

    public static boolean isNativeLoaded() {
        return LOADED;
    }

    public static String getLoadError() {
        return LOAD_ERROR;
    }

    public static String getVersion() {
        return LOADED ? nativeGetVersion() : "unavailable";
    }

    public static boolean isVulkanLoaderPresent() {
        return LOADED && nativeIsVulkanLoaderPresent();
    }

    private static native String nativeGetVersion();
    private static native boolean nativeIsVulkanLoaderPresent();
}
