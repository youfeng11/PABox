// Chromium uses this executable for every subprocess. Only the GPU process
// needs a Bionic domain on its main thread. Keep the other children on glibc.
#define _GNU_SOURCE
#include "bridge.h"
#include "gpu-buffer.h"
#include <sys/socket.h>
#include <errno.h>
#include "graphics-arguments.h"
#include "loader_image.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

extern char **environ;

static bool inherit(const char *entry) {
    return strncmp(entry, "LD_", 3) && strncmp(entry, "GLIBC_TUNABLES=", 15) &&
           strncmp(entry, "PRIDROID_WORKER_BRIDGE=", sizeof("PRIDROID_WORKER_BRIDGE=") - 1);
}

// The SDK builds the aux vector and accepts at most 16 arguments. Chromium
// supplies more, so prepend a full argv and environment below the SDK frame.
// Bionic's original stack stays mapped throughout the lifetime of the worker.
static void *guest_stack(uintptr_t *base, uintptr_t *seed, char **args, size_t argc, char *address) {
    uintptr_t *env = seed + seed[0] + 2;
    uintptr_t *aux = env;
    while (*aux) ++aux;
    ++aux;
    uintptr_t *end = aux;
    while (*end != AT_NULL) end += 2;
    end += 2;

    size_t words = argc + 3 + (size_t)(end - env);
    for (char **p = environ; *p; ++p) ++words;
    size_t bytes = 0;
    for (size_t i = 0; i < argc; ++i) bytes += strlen(args[i]) + 1;
    if ((size_t)((char *)seed - (char *)base) < bytes + words * sizeof(uintptr_t) + 4096) return NULL;

    char *str = (char *)seed - bytes;
    uintptr_t *frame = (void *)(((uintptr_t)str - words * sizeof(uintptr_t)) & ~(uintptr_t)15);
    uintptr_t *out = frame;
    *out++ = argc;
    for (size_t i = 0; i < argc; ++i) {
        size_t len = strlen(args[i]) + 1;
        *out++ = (uintptr_t)str;
        memcpy(str, args[i], len);
        str += len;
    }
    *out++ = 0;
    for (char **p = environ; *p; ++p) {
        if (inherit(*p)) *out++ = (uintptr_t)*p;
    }
    *out++ = (uintptr_t)address;
    for (; *env; ++env) {
        if (getenv("LC_ALL") && !strncmp((char *)*env, "LC_ALL=", 7)) continue;
        *out++ = *env;
    }
    *out++ = 0;
    memcpy(out, aux, (size_t)(end - aux) * sizeof(uintptr_t));
    return frame;
}

// Each connection has its own buffer cache. The XID precedes the existing
// frame packet so the game socket and wire format remain independent.
static bool present_web_frame(struct gpu_frame_request *frame) {
    static int fd = -1;
    static bool disabled;
    static bool logged;
    // Skip Chromium's 1x1 initialization surface and Steam's 4x2 menu placeholders.
    if (disabled || frame->width <= 8 || frame->height <= 8) return false;
    const char *path = getenv("PABOX_WEB_SOCKET");
    if (!path || !*path) return false;
    if (fd < 0) fd = connect_gpu_receiver(path);
    enum gpu_surface_state state = GPU_SURFACE_HIDDEN;
    const char *stage = "connect";
    enum gpu_frame_status status = GPU_FRAME_FAILED;
    if (fd >= 0) {
        stage = "window";
        if (send(fd, &frame->drawable, sizeof(frame->drawable), MSG_NOSIGNAL) == sizeof(frame->drawable)) {
            stage = "blit";
            status = present_gpu_buffer(fd, frame->width, frame->height, false, &state);
        }
    }
    if (status == GPU_FRAME_PRESENTED) {
        if (!logged && frame->width >= 640 && state != GPU_SURFACE_HIDDEN) {
            fprintf(stderr, "WebHelper AHardwareBuffer XID %x (%dx%d)\n",
                    frame->drawable, frame->width, frame->height);
            logged = true;
        }
        return state != GPU_SURFACE_HIDDEN;
    }
    fprintf(stderr, "WebHelper buffer failed at %s: xid=%x %dx%d status=%d errno=%d\n",
            stage, frame->drawable, frame->width, frame->height, status, errno);
    if (fd >= 0) close(fd);
    clear_gpu_buffer_pool();
    disabled = true;
    fprintf(stderr, "WebHelper AHardwareBuffer unavailable, using X11 presentation\n");
    return false;
}

int main(int argc, char **argv) {
    bool gpu = false;
    for (int i = 1; i < argc; ++i) {
        if (!strncmp(argv[i], "--type=", 7)) {
            gpu = !strcmp(argv[i], "--type=gpu-process");
            break;
        }
    }
    char *loader = getenv("TGCOMPAT_LD_SO");
    char *helper = getenv("TGCOMPAT_PROC_SELF_EXE");
    char *libs = getenv(gpu ? "PABOX_WEB_GL_PATH" : "TGCOMPAT_LIBRARY_PATH");
    char *preload = getenv(gpu ? "PABOX_WEB_GL_PRELOAD" : "TGCOMPAT_EXEC_LD_PRELOAD");
    if (!loader || !helper || !libs || !preload || argc < 2) return 2;
    char **args = calloc((size_t)argc + 8, sizeof(*args));
    if (!args) return 2;
    char *prefix[] = {loader, "--argv0", helper, "--library-path", libs, "--preload", preload, helper};
    memcpy(args, prefix, sizeof(prefix));
    memcpy(args + 8, argv + 1, (size_t)argc * sizeof(*argv));
    if (!gpu) {
        execv(loader, args);
        perror("WebHelper child");
        return 3;
    }

    unsetenv("PABOX_SFPEW");
    // Only the GPU subprocess leaves the Husk root. Its temporary directory
    // must be the real, shared session path for the CEF shared-memory files.
    const char *tmp = getenv("STEAM_TMP");
    if (!tmp || tmp[0] != '/' || setenv("TMPDIR", tmp, 1) != 0) return 2;
    struct graphics_batch batch = {0};
    struct egl_bridge bridge = {
        .swap = domain_swap, .android_tid = gettid(), .gpu_output = true, .batch = &batch,
    };
    if (!graphics_resolve(&bridge)) return 4;
    char address[64];
    snprintf(address, sizeof(address), "PRIDROID_WORKER_BRIDGE=%lx", (unsigned long)&bridge);
    const size_t size = 8 * 1024 * 1024;
    const size_t page = sysconf(_SC_PAGESIZE);
    char *mapping = mmap(NULL, size + 2 * page, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (mapping == MAP_FAILED || mprotect(mapping + page, size, PROT_READ | PROT_WRITE)) return 5;
    void *base = mapping + page;
    struct gw_bootstrap_image image;
    void *seed;
    int rc = gw_bootstrap_map_checked(loader, &image);
    if (!rc) rc = gw_bootstrap_stack_checked(image, base, size, args, 8, &seed);
    if (rc) {
        fprintf(stderr, "WebHelper GPU bootstrap failed (%d)\n", rc);
        return 6;
    }
    bridge.gnu.sp = (uintptr_t)guest_stack(base, seed, args, (size_t)argc + 7, address);
    if (!bridge.gnu.sp) return 7;
    bridge.gnu.pc = (uintptr_t)image.entry;
    fprintf(stderr, "WebHelper GPU using glibc-worker GLES\n");
    for (;;) {
        domain_swap(&bridge.android, &bridge.gnu);
        if (bridge.guest_tid != bridge.android_tid || !bridge.gnu.tp ||
            bridge.gnu.tp == bridge.android.tp || !bridge.arguments) return 8;
        if (bridge.request == PRIDROID_PRESENT_FRAME) {
            struct gpu_frame_request *frame = bridge.arguments;
            frame->presented = present_web_frame(frame);
        } else if (!graphics_dispatch(&bridge)) {
            fprintf(stderr, "WebHelper GLES dispatch failed (%d)\n", bridge.request);
            return 8;
        }
    }
}
