#include "gpu-buffer.h"

#include <android/hardware_buffer.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

struct buffer_api {
    PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC client_buffer;
    PFNEGLCREATEIMAGEKHRPROC create_image;
    PFNEGLDESTROYIMAGEKHRPROC destroy_image;
    PFNGLEGLIMAGETARGETTEXTURE2DOESPROC bind_image;
    PFNEGLCREATESYNCKHRPROC create_sync;
    PFNEGLDESTROYSYNCKHRPROC destroy_sync;
    PFNEGLDUPNATIVEFENCEFDANDROIDPROC fence_fd;
};

struct import {
    EGLDisplay display;
    EGLContext context;
    EGLImageKHR image;
    GLuint texture;
    GLuint framebuffer;
};

static struct buffer_api buffer_api;
static bool buffer_api_resolved;

static const struct buffer_api *resolve_buffer_api(void) {
    if (buffer_api_resolved) return &buffer_api;
    buffer_api = (struct buffer_api) {
        .client_buffer = (void *)eglGetProcAddress("eglGetNativeClientBufferANDROID"),
        .create_image = (void *)eglGetProcAddress("eglCreateImageKHR"),
        .destroy_image = (void *)eglGetProcAddress("eglDestroyImageKHR"),
        .bind_image = (void *)eglGetProcAddress("glEGLImageTargetTexture2DOES"),
        .create_sync = (void *)eglGetProcAddress("eglCreateSyncKHR"),
        .destroy_sync = (void *)eglGetProcAddress("eglDestroySyncKHR"),
        .fence_fd = (void *)eglGetProcAddress("eglDupNativeFenceFDANDROID"),
    };
    buffer_api_resolved = true;
    return &buffer_api;
}

static void release_buffer(const struct buffer_api *api, struct import *image) {
    if (image->context != EGL_NO_CONTEXT && image->context == eglGetCurrentContext() &&
            image->display == eglGetCurrentDisplay()) {
        glDeleteFramebuffers(1, &image->framebuffer);
        glDeleteTextures(1, &image->texture);
    }
    if (image->image != EGL_NO_IMAGE_KHR) api->destroy_image(image->display, image->image);
    *image = (struct import){0};
}

static bool import_buffer(const struct buffer_api *api, EGLDisplay display,
                          AHardwareBuffer *buffer, struct import *image) {
    if (!api->client_buffer || !api->create_image || !api->destroy_image || !api->bind_image) return false;
    EGLClientBuffer client = api->client_buffer(buffer);
    if (!client) return false;
    image->display = display;
    image->context = eglGetCurrentContext();
    image->image = api->create_image(display, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, client, NULL);
    if (image->image == EGL_NO_IMAGE_KHR) return false;

    GLint binding;
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &binding);
    glGenTextures(1, &image->texture);
    glBindTexture(GL_TEXTURE_2D, image->texture);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    api->bind_image(GL_TEXTURE_2D, image->image);
    glBindTexture(GL_TEXTURE_2D, binding);
    GLint draw;
    glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &draw);
    glGenFramebuffers(1, &image->framebuffer);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, image->framebuffer);
    glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, image->texture, 0);
    const GLenum status = glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, draw);
    const GLenum error = glGetError();
    if (status != GL_FRAMEBUFFER_COMPLETE || error != GL_NO_ERROR) {
        fprintf(stderr, "GPU frame import failed (0x%x, framebuffer status 0x%x)\n", error, status);
        release_buffer(api, image);
        return false;
    }
    return true;
}

static bool frame_has_color(int width, int height) {
    const int positions[][2] = {{1, 1}, {1, 3}, {2, 2}, {3, 1}, {3, 3}};
    for (unsigned int i = 0; i < sizeof(positions) / sizeof(positions[0]); ++i) {
        unsigned char pixel[4] = {0};
        glReadPixels(width * positions[i][0] / 4, height * positions[i][1] / 4,
                     1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
        if (pixel[0] || pixel[1] || pixel[2]) return true;
    }
    return false;
}

struct buffer_slot {
    AHardwareBuffer *buffer;
    struct import image;
    uint64_t generation;
    bool registered;
    uint32_t width;
    uint32_t height;
    bool in_flight;
    bool has_release_fence;
    int release_fence;
};

static struct buffer_slot pool[GPU_BUFFER_POOL_SIZE];
static bool logged_reuse;
static uint64_t next_generation;

void clear_gpu_buffer_pool(void) {
    for (int i = 0; i < GPU_BUFFER_POOL_SIZE; ++i) {
        struct buffer_slot *slot = &pool[i];
        release_buffer(&buffer_api, &slot->image);
        if (slot->buffer) AHardwareBuffer_release(slot->buffer);
        if (slot->has_release_fence) close(slot->release_fence);
        *slot = (struct buffer_slot){0};
    }
}

static bool slot_available(struct buffer_slot *slot) {
    if (slot->in_flight) return false;
    if (!slot->has_release_fence) return true;
    struct pollfd fence = {.fd = slot->release_fence, .events = POLLIN};
    if (poll(&fence, 1, 0) != 1 || !(fence.revents & POLLIN)) return false;
    close(slot->release_fence);
    slot->has_release_fence = false;
    return true;
}

static struct buffer_slot *available_buffer(const struct buffer_api *api,
                                            const AHardwareBuffer_Desc *description) {
    struct buffer_slot *free_slot = NULL;
    for (int i = 0; i < GPU_BUFFER_POOL_SIZE; ++i) {
        struct buffer_slot *slot = &pool[i];
        if (!slot_available(slot)) continue;
        if (slot->buffer && slot->width == description->width && slot->height == description->height) {
            if (!logged_reuse) {
                fprintf(stderr, "Reusing released Android GPU buffers\n");
                logged_reuse = true;
            }
            return slot;
        }
        if (!free_slot) free_slot = slot;
    }
    if (!free_slot) return NULL;
    release_buffer(api, &free_slot->image);
    if (free_slot->buffer) AHardwareBuffer_release(free_slot->buffer);
    free_slot->buffer = NULL;
    if (AHardwareBuffer_allocate(description, &free_slot->buffer) != 0) return NULL;
    free_slot->generation = ++next_generation;
    free_slot->registered = false;
    free_slot->width = description->width;
    free_slot->height = description->height;
    return free_slot;
}

static bool await_frame_reply(int socket, enum gpu_surface_state *surface_state) {
    struct pollfd pending = {.fd = socket, .events = POLLIN};
    struct gpu_buffer_key released;
    int fence;
    if (poll(&pending, 1, 5000) != 1 || !receive_gpu_reply(socket, &released, &fence, surface_state)) return false;
    if (!released.slot) return true;

    struct buffer_slot *slot = &pool[released.slot - 1];
    // A surface callback can release an older buffer after this slot has been replaced.
    if (slot->generation != released.generation) {
        if (fence >= 0) close(fence);
        return true;
    }
    if (!slot->in_flight) {
        if (fence >= 0) close(fence);
        return false;
    }
    slot->in_flight = false;
    slot->has_release_fence = fence >= 0;
    slot->release_fence = fence;
    return true;
}

static enum gpu_frame_status submit_buffer(int socket, struct buffer_slot *slot, AHardwareBuffer *buffer,
                                           int fence, enum gpu_surface_state *surface_state) {
    const struct gpu_buffer_key key = {
        .slot = slot ? (uint8_t)(slot - pool + 1) : 0,
        .generation = slot ? slot->generation : 0,
    };
    const AHardwareBuffer *registration = slot && slot->registered ? NULL : buffer;
    if (!send_gpu_frame(socket, registration, fence, key)) {
        perror("Sending GPU frame buffer");
        return GPU_FRAME_FAILED;
    }
    if (slot) {
        slot->in_flight = true;
        slot->registered = true;
    }
    if (await_frame_reply(socket, surface_state)) return GPU_FRAME_PRESENTED;
    fprintf(stderr, "Android did not acknowledge the GPU frame\n");
    return GPU_FRAME_FAILED;
}

enum gpu_frame_status present_gpu_buffer(int socket, int width, int height, bool verify_content,
                                         enum gpu_surface_state *surface_state) {
    const EGLDisplay display = eglGetCurrentDisplay();
    const EGLSurface surface = eglGetCurrentSurface(EGL_READ);
    EGLint surface_width, surface_height;
    if (display == EGL_NO_DISPLAY || surface == EGL_NO_SURFACE ||
            !eglQuerySurface(display, surface, EGL_WIDTH, &surface_width) ||
            !eglQuerySurface(display, surface, EGL_HEIGHT, &surface_height)) {
        fprintf(stderr, "GPU frame has no current EGL surface (0x%x)\n", eglGetError());
        return GPU_FRAME_FAILED;
    }
    if (width <= 1 || height <= 1 || width > surface_width || height > surface_height) {
        return GPU_FRAME_PENDING;
    }
    // Legacy GL calls can leave an error pending even when presentation is valid.
    GLenum prior_error;
    while ((prior_error = glGetError()) != GL_NO_ERROR) {
        if (prior_error == GL_CONTEXT_LOST_KHR) {
            fprintf(stderr, "GPU frame context was lost\n");
            return GPU_FRAME_FAILED;
        }
    }

    const AHardwareBuffer_Desc description = {
        .width = width, .height = height, .layers = 1,
        .format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM,
        .usage = AHARDWAREBUFFER_USAGE_GPU_FRAMEBUFFER | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE,
    };
    // Keep startup probing and any frames with all slots in use on the one-shot path.
    const struct buffer_api *api = resolve_buffer_api();
    bool pool_frame = !verify_content;
#ifdef PABOX_WEBHELPER
    // A menu may remain hidden for the lifetime of Steam. Reserve the reusable
    // slots for large, frequently repainted WebHelper surfaces.
    pool_frame = pool_frame && width >= 640;
#endif
    struct buffer_slot *slot = pool_frame ? available_buffer(api, &description) : NULL;
    AHardwareBuffer *buffer = slot ? slot->buffer : NULL;
    int allocated = slot ? 0 : AHardwareBuffer_allocate(&description, &buffer);
    if (allocated != 0) {
        fprintf(stderr, "GPU frame allocation failed (%dx%d, status %d)\n", width, height, allocated);
        return GPU_FRAME_FAILED;
    }

    struct import temporary_image = {0};
    struct import *image = slot ? &slot->image : &temporary_image;
    if (image->image != EGL_NO_IMAGE_KHR &&
            (image->display != display || image->context != eglGetCurrentContext())) {
        release_buffer(api, image);
    }
    enum gpu_frame_status status = GPU_FRAME_FAILED;
    int fence = -1;
    if (image->image != EGL_NO_IMAGE_KHR || import_buffer(api, display, buffer, image)) {
        GLint draw;
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &draw);
        const GLboolean scissor = glIsEnabled(GL_SCISSOR_TEST);
        if (scissor) glDisable(GL_SCISSOR_TEST);
        // MobileGL tracks the desktop binding separately. Its native read binding
        // can still point at a texture atlas while the game presents framebuffer 0.
        static int use_default_read = -1;
        if (use_default_read < 0) {
            const char *renderer = getenv("PABOX_RENDERER");
            use_default_read = renderer && strcmp(renderer, "mobilegl") == 0;
        }
        GLint previous_read = 0;
        if (use_default_read) {
            glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &previous_read);
            if (previous_read) glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
        }
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, image->framebuffer);
        glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        GLenum copy_error = glGetError();
        bool copied = copy_error == GL_NO_ERROR;
        if (!copied) {
            GLint read;
            glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &read);
            fprintf(stderr, "GPU frame copy failed (0x%x, read framebuffer %d, status 0x%x)\n",
                    copy_error, read, glCheckFramebufferStatus(GL_READ_FRAMEBUFFER));
        }
        if (copied && verify_content) {
            GLint read;
            glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &read);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, image->framebuffer);
            bool has_color = frame_has_color(width, height);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, read);
            GLenum read_error = glGetError();
            copied = has_color && read_error == GL_NO_ERROR;
            if (read_error != GL_NO_ERROR) {
                fprintf(stderr, "GPU frame verification failed (0x%x)\n", read_error);
            } else if (!has_color) {
                status = GPU_FRAME_PENDING;
                static unsigned int pending_frames;
                if ((pending_frames++ % 30) == 0) {
                    bool source_color = frame_has_color(width, height);
                    fprintf(stderr, "GPU startup color check: %dx%d, source=%s (0x%x)\n",
                            width, height, source_color ? "colored" : "black", glGetError());
                }
            }
        }
        if (copied && api->create_sync && api->destroy_sync && api->fence_fd) {
            EGLSyncKHR sync = api->create_sync(display, EGL_SYNC_NATIVE_FENCE_ANDROID, NULL);
            if (sync != EGL_NO_SYNC_KHR) {
                glFlush();
                fence = api->fence_fd(display, sync);
                api->destroy_sync(display, sync);
            }
            if (fence < 0) fprintf(stderr, "GPU frame fence creation failed (0x%x)\n", eglGetError());
        }
        if (previous_read) glBindFramebuffer(GL_READ_FRAMEBUFFER, previous_read);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, draw);
        if (scissor) glEnable(GL_SCISSOR_TEST);
    } else {
        fprintf(stderr, "GPU frame EGL image import failed (0x%x)\n", eglGetError());
    }
    if (fence >= 0) status = submit_buffer(socket, slot, buffer, fence, surface_state);
    if (fence >= 0) close(fence);
    if (!slot) {
        release_buffer(api, image);
        AHardwareBuffer_release(buffer);
    }
    return status;
}
