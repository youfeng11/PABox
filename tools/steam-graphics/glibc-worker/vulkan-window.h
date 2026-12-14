#pragma once

#include "gpu-buffer.h"
#include <EGL/egl.h>

// Only the game worker owns these surfaces. The EGL functions come from the
// same MobileGL dispatch as the context, never Android's GLES implementation.
EGLSurface vulkan_window(EGLDisplay display, EGLConfig config, const EGLint *attrs,
                         PFNEGLCREATEWINDOWSURFACEPROC create, PFNEGLSWAPBUFFERSPROC swap);
void vulkan_current(EGLSurface surface);
void vulkan_destroy(EGLDisplay display, EGLSurface surface);
bool vulkan_active(void);
enum gpu_frame_status vulkan_present(int socket, int width, int height, enum gpu_surface_state *state);
