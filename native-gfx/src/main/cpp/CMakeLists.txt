cmake_minimum_required(VERSION 3.22.1)
project(smoothnya_gfx LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Never link libvulkan.so statically/directly: Vulkan is loaded dynamically via dlopen()
# so API 28 devices without Vulkan ICDs still load libsmoothnya_gfx.so and fall back to GLES 3.2.
add_library(smoothnya_gfx SHARED
    gpu_probe.cpp
    sr_algorithms.cpp
    vulkan_pipeline.cpp
    gles_pipeline.cpp
    smoothnya_gfx_jni.cpp
)

target_compile_options(smoothnya_gfx PRIVATE
    -Wall
    -Wextra
    -Werror=return-type
)

find_library(log-lib log)
find_library(android-lib android)
find_library(egl-lib EGL)
find_library(gles3-lib GLESv3)

target_link_libraries(smoothnya_gfx
    ${log-lib}
    ${android-lib}
    ${egl-lib}
    ${gles3-lib}
    dl
)

# Milestone 9: Benchmark-gated lightweight neural SR + clean-room pyramidal optical-flow FG
target_sources(smoothnya_gfx PRIVATE
    ncnn_upscaler.cpp
    optical_flow_fg.cpp
)

# Optional upstream Tencent ncnn (BSD-3-Clause) Vulkan FP16 integration.
# Pass -DSMOOTHNYA_NCNN_DIR=<path-to-ncnn-android-vulkan-sdk> to enable SMOOTHNYA_WITH_NCNN=1.
set(SMOOTHNYA_NCNN_DIR "" CACHE PATH "Optional path to upstream Tencent ncnn Android Vulkan SDK")
if(SMOOTHNYA_NCNN_DIR AND EXISTS "${SMOOTHNYA_NCNN_DIR}")
    set(_ncnn_cmake_dir "")
    if(EXISTS "${SMOOTHNYA_NCNN_DIR}/${ANDROID_ABI}/lib/cmake/ncnn/ncnnConfig.cmake")
        set(_ncnn_cmake_dir "${SMOOTHNYA_NCNN_DIR}/${ANDROID_ABI}/lib/cmake/ncnn")
    elseif(EXISTS "${SMOOTHNYA_NCNN_DIR}/lib/cmake/ncnn/ncnnConfig.cmake")
        set(_ncnn_cmake_dir "${SMOOTHNYA_NCNN_DIR}/lib/cmake/ncnn")
    endif()

    if(_ncnn_cmake_dir)
        set(ncnn_DIR "${_ncnn_cmake_dir}")
        find_package(ncnn QUIET CONFIG)
        if(ncnn_FOUND)
            target_compile_definitions(smoothnya_gfx PRIVATE SMOOTHNYA_WITH_NCNN=1)
            target_link_libraries(smoothnya_gfx ncnn)
            message(STATUS "SmoothNya: Linked upstream Tencent ncnn from ${_ncnn_cmake_dir}")
        endif()
    elseif(EXISTS "${SMOOTHNYA_NCNN_DIR}/include/ncnn/net.h" AND EXISTS "${SMOOTHNYA_NCNN_DIR}/lib/libncnn.a")
        target_compile_definitions(smoothnya_gfx PRIVATE SMOOTHNYA_WITH_NCNN=1)
        target_include_directories(smoothnya_gfx PRIVATE "${SMOOTHNYA_NCNN_DIR}/include")
        target_link_libraries(smoothnya_gfx "${SMOOTHNYA_NCNN_DIR}/lib/libncnn.a")
        message(STATUS "SmoothNya: Linked static Tencent ncnn from ${SMOOTHNYA_NCNN_DIR}")
    endif()
endif()
