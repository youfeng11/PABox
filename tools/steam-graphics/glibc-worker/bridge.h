#ifndef PRIDROID_WORKER_EGL_BRIDGE_H
#define PRIDROID_WORKER_EGL_BRIDGE_H

#include "domain_context.h"
#include "graphics-commands.h"
#include <stdbool.h>

enum { PRIDROID_PRESENT_FRAME = -1, PRIDROID_GRAPHICS_BATCH = -2 };

struct graphics_batch;

struct gpu_frame_request {
    int width, height;
    bool presented;
#ifdef PABOX_WEBHELPER
    uint32_t drawable;
#endif
};

struct egl_bridge {
    struct domain android;
    struct domain gnu;
    void (*swap)(struct domain *from, struct domain *to);
    bool available[GRAPHICS_COMMAND_COUNT];
    bool gpu_output;
    bool gpu_presented;
    int request;
    void *arguments;
    int android_tid;
    int guest_tid;
    uintptr_t guest_tp;
    struct graphics_batch *batch;
};

void pridroid_egl_attach(struct egl_bridge *bridge);
bool graphics_resolve(struct egl_bridge *bridge);
bool graphics_dispatch(struct egl_bridge *bridge);

#endif
