#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>

#define LOG_TAG "SmoothNyaGfx"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

extern "C" JNIEXPORT jstring JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeGetVersion(JNIEnv* env, jclass) {
    return env->NewStringUTF("smoothnya-gfx-2.0.0-baseline");
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_hzlock_coloros_nativegfx_NativeGfxBridge_nativeIsVulkanLoaderPresent(JNIEnv*, jclass) {
    void* lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (lib != nullptr) {
        dlclose(lib);
        return JNI_TRUE;
    }
    return JNI_FALSE;
}
