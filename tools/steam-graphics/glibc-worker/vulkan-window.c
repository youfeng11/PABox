#include "vulkan-window.h"

#include <android/hardware_buffer.h>
#include <media/NdkImageReader.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>

struct window {
    AImageReader *reader;
    EGLDisplay display;
    EGLSurface surface;
    PFNEGLSWAPBUFFERSPROC swap;
    int width, height;
    struct window *next;
};

// GLX creates the new drawable before destroying the old one during resize.
static struct window *windows, *current;
static struct {
    struct window *owner;
    AImage *image;
    uint64_t generation;
} slots[GPU_BUFFER_POOL_SIZE];
static uint64_t generation;

EGLSurface vulkan_window(EGLDisplay display, EGLConfig config, const EGLint *attrs,
                         PFNEGLCREATEWINDOWSURFACEPROC create, PFNEGLSWAPBUFFERSPROC swap) {
    int width = 0, height = 0;
    for (const EGLint *p = attrs; p && *p != EGL_NONE; p += 2) {
        if (*p == EGL_WIDTH) width = p[1];
        if (*p == EGL_HEIGHT) height = p[1];
    }
    if (!create || !swap || width < 1 || height < 1 || width > 16384 || height > 16384)
        return EGL_NO_SURFACE;
    struct window *w = calloc(1, sizeof(*w));
    if (!w) return EGL_NO_SURFACE;
    ANativeWindow *native = NULL;
    media_status_t rc = AImageReader_newWithUsage(width, height, AIMAGE_FORMAT_RGBA_8888,
            AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE, GPU_BUFFER_POOL_SIZE + 1, &w->reader);
    if (rc == AMEDIA_OK) rc = AImageReader_getWindow(w->reader, &native);
    if (rc == AMEDIA_OK && native) w->surface = create(display, config, native, NULL);
    if (!w->surface) {
        fprintf(stderr, "DirectVulkan window failed (%dx%d, reader=%d)\n", width, height, rc);
        if (w->reader) AImageReader_delete(w->reader);
        free(w);
        return EGL_NO_SURFACE;
    }
    w->display = display;
    w->swap = swap;
    w->width = width;
    w->height = height;
    w->next = windows;
    windows = w;
    fprintf(stderr, "DirectVulkan AImageReader %dx%d\n", width, height);
    return w->surface;
}

void vulkan_current(EGLSurface surface) {
    current = windows;
    while (current && current->surface != surface) current = current->next;
}

bool vulkan_active(void) { return current != NULL; }

void vulkan_destroy(EGLDisplay display, EGLSurface surface) {
    for (struct window **link = &windows; *link;) {
        struct window *w = *link;
        if (w->display != display || (surface && surface != w->surface)) {
            link = &w->next;
            continue;
        }
        if (current == w) current = NULL;
        for (int i = 0; i < GPU_BUFFER_POOL_SIZE; ++i) {
            if (slots[i].owner != w) continue;
            // The retired reader has no producer left. Android retains its own
            // references until the last display transaction finishes.
            AImage_delete(slots[i].image);
            slots[i].owner = NULL;
            slots[i].image = NULL;
        }
        *link = w->next;
        AImageReader_delete(w->reader);
        free(w);
    }
}

enum gpu_frame_status vulkan_present(int socket, int width, int height, enum gpu_surface_state *state) {
    struct window *w = current;
    if (!w || width != w->width || height != w->height) return GPU_FRAME_FAILED;
    unsigned i = 0;
    while (i < GPU_BUFFER_POOL_SIZE && slots[i].image) ++i;
    if (i == GPU_BUFFER_POOL_SIZE || !w->swap(w->display, w->surface)) {
        fprintf(stderr, "Vulkan swap unavailable (held slots=%u)\n", i);
        return GPU_FRAME_FAILED;
    }

    int acquire = -1;
    AImage *image = NULL;
    media_status_t rc = AImageReader_acquireNextImageAsync(w->reader, &image, &acquire);
    if (rc == AMEDIA_IMGREADER_NO_BUFFER_AVAILABLE) return GPU_FRAME_PENDING;
    if (rc != AMEDIA_OK || !image) {
        fprintf(stderr, "Vulkan image acquisition failed (%d)\n", rc);
        return GPU_FRAME_FAILED;
    }
    AHardwareBuffer *buffer = NULL;
    if (AImage_getHardwareBuffer(image, &buffer) != AMEDIA_OK || !buffer) {
        AImage_deleteAsync(image, acquire);
        return GPU_FRAME_FAILED;
    }
    // ImageReader owns the queue. Retain each acquired image until the
    // compositor returns its key, then transfer the release fence back to it.
    const struct gpu_buffer_key key = {.slot = i + 1, .upright = true, .generation = ++generation};
    slots[i].owner = w;
    slots[i].image = image;
    slots[i].generation = key.generation;
    bool sent = send_gpu_frame(socket, buffer, acquire, key);
    if (acquire >= 0) close(acquire);
    struct pollfd pollfd = {.fd = socket, .events = POLLIN};
    struct gpu_buffer_key released;
    int fence = -1;
    if (!sent || poll(&pollfd, 1, 5000) != 1 ||
            !receive_gpu_reply(socket, &released, &fence, state)) {
        fprintf(stderr, "Vulkan frame acknowledgement failed\n");
        return GPU_FRAME_FAILED;
    }
    if (released.slot) {
        unsigned n = released.slot - 1;
        if (slots[n].image && slots[n].generation == released.generation) {
            AImage_deleteAsync(slots[n].image, fence);
            slots[n].owner = NULL;
            slots[n].image = NULL;
        } else if (fence >= 0) close(fence);
    }
    return GPU_FRAME_PRESENTED;
}
