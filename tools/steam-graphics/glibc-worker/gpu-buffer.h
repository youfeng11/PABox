#ifndef PRIDROID_GPU_BUFFER_H
#define PRIDROID_GPU_BUFFER_H

#include "gpu-buffer-wire.h"

enum gpu_frame_status { GPU_FRAME_FAILED, GPU_FRAME_PENDING, GPU_FRAME_PRESENTED };

enum gpu_frame_status present_gpu_buffer(int socket, int width, int height, bool verify_content,
                                         enum gpu_surface_state *surface_state);
void clear_gpu_buffer_pool(void);

#endif
