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

int open_gpu_frame_socket(const char *path);
int connect_gpu_receiver(const char *path);
bool send_gpu_frame(int socket, const struct AHardwareBuffer *buffer, int fence, uint8_t slot);
bool receive_gpu_frame(int socket, struct AHardwareBuffer **buffer, int *fence, uint8_t *slot);
bool send_gpu_reply(int socket, uint8_t released_slot, int release_fence, enum gpu_surface_state surface);
bool receive_gpu_reply(int socket, uint8_t *released_slot, int *release_fence, enum gpu_surface_state *surface);

#ifdef __cplusplus
}
#endif

#endif
