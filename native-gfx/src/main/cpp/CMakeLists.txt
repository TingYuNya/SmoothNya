cmake_minimum_required(VERSION 3.22.1)
project(smoothnya_gfx LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(smoothnya_gfx SHARED
    smoothnya_gfx_jni.cpp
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
)
