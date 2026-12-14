#ifndef PRIDROID_GPU_BUFFER_WIRE_H
#define PRIDROID_GPU_BUFFER_WIRE_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

struct AHardwareBuffer;

enum { GPU_BUFFER_POOL_SIZE = 3 };
enum gpu_surface_state { GPU_SURFACE_HIDDEN, GPU_SURFACE_VISIBLE, GPU_SURFACE_ATTACHED };

struct gpu_buffer_key {
    uint8_t slot;
    bool upright; // Vulkan swapchain images already have top-left origin.
    uint64_t generation;
};

struct gpu_frame_cache {
    struct AHardwareBuffer *buffers[GPU_BUFFER_POOL_SIZE];
    uint64_t generations[GPU_BUFFER_POOL_SIZE];
};

int open_gpu_frame_socket(const char *path);
int connect_gpu_receiver(const char *path);
// A non-null buffer registers or replaces a slot. A null buffer references its registered generation.
bool send_gpu_frame(int socket, const struct AHardwareBuffer *buffer, int fence, struct gpu_buffer_key key);
// Returns one buffer reference owned by the caller, including when a cached slot is reused.
bool receive_gpu_frame(int socket, struct gpu_frame_cache *cache, struct AHardwareBuffer **buffer,
                       int *fence, struct gpu_buffer_key *key);
void clear_gpu_frame_cache(struct gpu_frame_cache *cache);
bool send_gpu_reply(int socket, struct gpu_buffer_key released, int release_fence, enum gpu_surface_state surface);
bool receive_gpu_reply(int socket, struct gpu_buffer_key *released, int *release_fence, enum gpu_surface_state *surface);

#ifdef __cplusplus
}
#endif

#endif
