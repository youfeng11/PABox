cmake_minimum_required(VERSION 3.22.1)
project(pabox LANGUAGES C CXX)
set(CMAKE_C_STANDARD 11)

# Steam desktop compatibility tools for the Android APK.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    add_subdirectory(steam_runtime)
endif()

set(STEAM_GPU_BRIDGE ${CMAKE_CURRENT_SOURCE_DIR}/../../../../tools/steam-graphics/glibc-worker)
add_library(pridroid_steam_gpu SHARED steam_gpu_surface.cpp steam_web_frames.cpp
    ${STEAM_GPU_BRIDGE}/gpu-buffer-wire.c)
target_include_directories(pridroid_steam_gpu PRIVATE ${STEAM_GPU_BRIDGE})
target_link_libraries(pridroid_steam_gpu PRIVATE android EGL GLESv3 log)
