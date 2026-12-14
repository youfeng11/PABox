#define _GNU_SOURCE
#include "bridge.h"
#include "loader_image.h"
#include "graphics-arguments.h"
#include "gpu-buffer.h"
#include "vulkan-window.h"

#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>

extern char **environ;

static bool inherit_guest_variable(const char *entry) {
    return strncmp(entry, "LD_", 3) != 0 &&
            strncmp(entry, "GLIBC_TUNABLES=", sizeof("GLIBC_TUNABLES=") - 1) != 0 &&
            strncmp(entry, "PRIDROID_WORKER_BRIDGE=", sizeof("PRIDROID_WORKER_BRIDGE=") - 1) != 0;
}

static void *prepare_game_stack(void *original, void *stack_base, char *bridge_variable) {
    const uintptr_t *source = original;
    const size_t argc = source[0];
    const size_t first_env = argc + 2;
    size_t end_env = first_env;
    while (source[end_env]) ++end_env;
    const size_t first_aux = end_env + 1;
    size_t end_aux = first_aux;
    while (source[end_aux] != AT_NULL) end_aux += 2;
    end_aux += 2;

    size_t extra_env = 1;
    for (char **entry = environ; *entry; ++entry) {
        if (inherit_guest_variable(*entry)) ++extra_env;
    }
    size_t argument_bytes = 0;
    for (size_t i = 1; i <= argc; ++i) {
        argument_bytes += strlen((const char *)source[i]) + 1;
    }
    const size_t table_bytes = (end_aux + extra_env) * sizeof(uintptr_t);
    const size_t free_bytes = (const char *)original - (const char *)stack_base;
    if (argument_bytes + table_bytes + 16 + 4096 > free_bytes) return NULL;

    // Box64 rewrites argv[0] using the distance between argument strings. Keep
    // them consecutive and in the same ascending address order as execve.
    char *argument = (char *)original - argument_bytes;
    uintptr_t *frame = (void *)(((uintptr_t)argument - table_bytes) & ~(uintptr_t)15);
    frame[0] = argc;
    for (size_t i = 1; i <= argc; ++i) {
        const char *value = (const char *)source[i];
        size_t bytes = strlen(value) + 1;
        memcpy(argument, value, bytes);
        frame[i] = (uintptr_t)argument;
        argument += bytes;
    }
    frame[argc + 1] = 0;

    size_t next = first_env;
    for (char **entry = environ; *entry; ++entry) {
        if (inherit_guest_variable(*entry)) frame[next++] = (uintptr_t)*entry;
    }
    frame[next++] = (uintptr_t)bridge_variable;
    for (size_t i = first_env; i < end_env; ++i) {
        const char *entry = (const char *)source[i];
        if (strncmp(entry, "LC_ALL=", sizeof("LC_ALL=") - 1) == 0 && getenv("LC_ALL")) continue;
        frame[next++] = source[i];
    }
    frame[next++] = 0;
    memcpy(frame + next, source + first_aux, (end_aux - first_aux) * sizeof(uintptr_t));
    return frame;
}

static unsigned int read_cpu_value(int cpu, const char *property) {
    char path[128];
    snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/%s", cpu, property);
    FILE *file = fopen(path, "re");
    if (!file) return 0;
    unsigned int value = 0;
    if (fscanf(file, "%u", &value) != 1) value = 0;
    fclose(file);
    return value;
}

static bool prefer_faster_game_cpus(void) {
    cpu_set_t allowed;
    if (sched_getaffinity(0, sizeof(allowed), &allowed) != 0 || CPU_COUNT(&allowed) < 2) return false;

    unsigned int capacity[CPU_SETSIZE] = {0};
    unsigned int highest_capacity = 0;
    for (int cpu = 0; cpu < CPU_SETSIZE; ++cpu) {
        if (!CPU_ISSET(cpu, &allowed)) continue;
        capacity[cpu] = read_cpu_value(cpu, "cpu_capacity");
        if (!capacity[cpu]) return false;
        if (capacity[cpu] > highest_capacity) highest_capacity = capacity[cpu];
    }

    cpu_set_t faster;
    CPU_ZERO(&faster);
    unsigned int highest_khz = 0;
    unsigned int other_khz = 0;
    for (int cpu = 0; cpu < CPU_SETSIZE; ++cpu) {
        if (capacity[cpu] != highest_capacity) continue;
        const unsigned int khz = read_cpu_value(cpu, "cpufreq/scaling_max_freq");
        if (!khz) return false;
        if (khz > highest_khz) {
            other_khz = highest_khz;
            highest_khz = khz;
            CPU_ZERO(&faster);
        } else if (khz < highest_khz && khz > other_khz) {
            other_khz = khz;
        }
        if (khz == highest_khz) CPU_SET(cpu, &faster);
    }

    // Only narrow affinity when equally capable cores have materially different OS limits.
    if (!other_khz || (uint64_t)highest_khz * 8 < (uint64_t)other_khz * 9) return false;
    if (sched_setaffinity(0, sizeof(faster), &faster) != 0) return false;
    fprintf(stderr, "Game thread prefers the %u MHz cores allowed by Android (other peers: %u MHz)\n",
            highest_khz / 1000, other_khz / 1000);
    return true;
}

static uint64_t monotonic_nanos(void) {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return (uint64_t)now.tv_sec * 1000000000 + now.tv_nsec;
}

struct render_times {
    uint64_t start;
    uint64_t native;
    uint64_t submit;
    unsigned int frames;
};

static void trace_graphics(struct render_times *times, const struct egl_bridge *bridge,
                           uint64_t start, uint64_t end) {
    const uint64_t elapsed = end - start;
    if (bridge->request != PRIDROID_PRESENT_FRAME) {
        times->native += elapsed;
        return;
    }
    const struct gpu_frame_request *frame = bridge->arguments;
    if (!frame->presented) return;
    if (!times->start) {
        *times = (struct render_times){.start = end};
        return;
    }
    times->submit += elapsed;
    if (++times->frames == 60) {
        const double average = 1000000.0 * times->frames;
        const uint64_t total = end - times->start;
        fprintf(stderr, "Worker GPU frame %.1fms: before submit %.1fms (GLES %.1fms), submit %.1fms\n",
                total / average, (total - times->submit) / average, times->native / average,
                times->submit / average);
        *times = (struct render_times){.start = end};
    }
}

int main(int argc, char **argv) {
    if (argc != 8 || strcmp(argv[1], "--game") != 0) {
        fprintf(stderr, "Expected --game, GNU loader, library path, GL bridge, Box64, game and GPU socket\n");
        return 2;
    }
    if (!getenv("HOME") || !*getenv("HOME")) {
        fprintf(stderr, "Box64 requires HOME in the GNU domain\n");
        return 2;
    }
    int buffer_socket = connect_gpu_receiver(argv[7]);
    if (buffer_socket < 0) {
        fprintf(stderr, "Could not connect to the GPU buffer receiver\n");
        return 8;
    }

    struct graphics_batch batch = {0};
    struct egl_bridge bridge = {
        .swap = domain_swap, .android_tid = gettid(), .gpu_output = true, .batch = &batch,
    };
    if (!graphics_resolve(&bridge)) return 8;
    char address[32];
    snprintf(address, sizeof(address), "%lx", (unsigned long)(uintptr_t)&bridge);
    char bridge_variable[64];
    snprintf(bridge_variable, sizeof(bridge_variable), "PRIDROID_WORKER_BRIDGE=%s", address);
    char *guest_args[] = {argv[2], "--library-path", argv[3], "--preload", argv[4], argv[5], argv[6]};
    const size_t arg_count = sizeof(guest_args) / sizeof(guest_args[0]);

    const size_t size = 8 * 1024 * 1024;
    const size_t page = sysconf(_SC_PAGESIZE);
    char *mapping = mmap(NULL, size + 2 * page, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (mapping == MAP_FAILED || mprotect(mapping + page, size, PROT_READ | PROT_WRITE) != 0) {
        perror("GNU stack");
        return 3;
    }

    struct gw_bootstrap_image loader;
    void *stack;
    int status = gw_bootstrap_map_checked(guest_args[0], &loader);
    if (!status) {
        status = gw_bootstrap_stack_checked(loader, mapping + page, size, guest_args, arg_count, &stack);
    }
    if (status) {
        fprintf(stderr, "GNU startup preparation failed (%d)\n", status);
        return 4;
    }
    stack = prepare_game_stack(stack, mapping + page, bridge_variable);
    if (!stack) {
        fprintf(stderr, "Box64 arguments do not fit in the GNU bootstrap stack\n");
        return 4;
    }

    bridge.gnu.sp = (uintptr_t)stack;
    bridge.gnu.pc = (uintptr_t)loader.entry;
    domain_swap(&bridge.android, &bridge.gnu);
    if (bridge.guest_tid != bridge.android_tid || !bridge.gnu.tp || bridge.gnu.tp == bridge.android.tp) {
        fprintf(stderr, "Expected distinct glibc and bionic TLS on the same Android thread\n");
        return 5;
    }

    const bool trace = getenv("PRIDROID_WORKER_TIMINGS") != NULL;
    struct render_times times = {0};
    unsigned int pending_frames = 0;
    unsigned int executed_draws = 0;
    bool fast_cpu_selected = false;
    unsigned int affinity_frames = 0;
    for (;;) {
        uint64_t start = trace ? monotonic_nanos() : 0;
        if (!bridge.arguments) return 6;
        if (bridge.request == PRIDROID_PRESENT_FRAME && buffer_socket >= 0) {
            struct gpu_frame_request *frame = bridge.arguments;
            enum gpu_surface_state surface = GPU_SURFACE_HIDDEN;
            enum gpu_frame_status status = vulkan_active()
                    ? vulkan_present(buffer_socket, frame->width, frame->height, &surface)
                    : present_gpu_buffer(buffer_socket, frame->width, frame->height, !bridge.gpu_presented, &surface);
            bool presented = status == GPU_FRAME_PRESENTED;
            if (presented && !bridge.gpu_presented) {
                fprintf(stderr, vulkan_active() ? "First Vulkan GPU frame delivered to Android\n" :
                                "First nonblack GPU frame delivered to Android\n");
            }
            if (presented && surface == GPU_SURFACE_ATTACHED) {
                if (prefer_faster_game_cpus()) fast_cpu_selected = true;
                affinity_frames = 0;
            } else if (presented && surface == GPU_SURFACE_VISIBLE &&
                       fast_cpu_selected && ++affinity_frames >= 32) {
                // The app's foreground CPU policy can be applied after the surface returns.
                prefer_faster_game_cpus();
                affinity_frames = 0;
            }
            frame->presented = presented;
            bridge.gpu_presented |= presented;
            if (status == GPU_FRAME_PENDING) ++pending_frames;
            else pending_frames = 0;
            if (status == GPU_FRAME_FAILED || pending_frames >= 90) {
                if (!bridge.gpu_presented) {
                    fprintf(stderr, "GPU output startup failed after %u draw calls\n", executed_draws);
                    return 9;
                }
                fprintf(stderr, "GPU frame delivery failed; closing direct output\n");
                close(buffer_socket);
                clear_gpu_buffer_pool();
                buffer_socket = -1;
                bridge.gpu_output = false;
            }
        } else {
            if (!graphics_dispatch(&bridge)) return 6;
            if (bridge.request == COMMAND_glDrawArrays || bridge.request == COMMAND_glDrawElements ||
                    bridge.request == COMMAND_glDrawRangeElements) ++executed_draws;
        }
        if (trace) trace_graphics(&times, &bridge, start, monotonic_nanos());
        domain_swap(&bridge.android, &bridge.gnu);
    }
}
