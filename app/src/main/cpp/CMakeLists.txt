cmake_minimum_required(VERSION 3.4.1)
project(pridroid)
message(STATUS "CMake configuring at: ${CMAKE_CURRENT_SOURCE_DIR}")
string(TIMESTAMP BUILD_TIME "%Y-%m-%d %H:%M:%S")
message(STATUS "Build time: ${BUILD_TIME}")
cmake_policy(SET CMP0079 NEW)
set(CMAKE_C_STANDARD 11)

# Steam desktop compatibility tools for the Android APK.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    add_subdirectory(steam_runtime)
endif()


# Present captured X11 pixels in an Android bitmap or surface.
add_library(pridroid_steam_frame SHARED steam_frame.c steam_touch_input.c)
target_link_libraries(pridroid_steam_frame PRIVATE android jnigraphics)

set(STEAM_GPU_BRIDGE ${CMAKE_CURRENT_SOURCE_DIR}/../../../../tools/steam-graphics/glibc-worker)
add_library(pridroid_steam_gpu SHARED steam_gpu_surface.cpp
    ${STEAM_GPU_BRIDGE}/gpu-buffer-wire.c)
target_include_directories(pridroid_steam_gpu PRIVATE ${STEAM_GPU_BRIDGE})
target_link_libraries(pridroid_steam_gpu PRIVATE android)
