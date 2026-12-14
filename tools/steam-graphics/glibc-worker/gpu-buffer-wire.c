#include "gpu-buffer-wire.h"

#include <android/hardware_buffer.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

static int create_socket(const char *path, struct sockaddr_un *address) {
    if (strlen(path) >= sizeof(address->sun_path)) return -1;
    *address = (struct sockaddr_un){.sun_family = AF_UNIX};
    strcpy(address->sun_path, path);
    return socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
}

int connect_gpu_receiver(const char *path) {
    struct sockaddr_un address;
    int fd = create_socket(path, &address);
    if (fd >= 0 && connect(fd, (struct sockaddr *)&address, sizeof(address)) != 0) {
        close(fd);
        return -1;
    }
    return fd;
}

static bool send_message(int socket, uint8_t kind, struct gpu_buffer_key key, int fence) {
    uint8_t payload[12] = {kind, key.slot, fence >= 0, key.upright};
    memcpy(payload + 4, &key.generation, sizeof(key.generation));
    struct iovec data = {.iov_base = payload, .iov_len = sizeof(payload)};
    union { struct cmsghdr alignment; char bytes[CMSG_SPACE(sizeof(int))]; } control = {0};
    struct msghdr message = {.msg_iov = &data, .msg_iovlen = 1};
    if (fence >= 0) {
        message.msg_control = control.bytes;
        message.msg_controllen = sizeof(control.bytes);
        struct cmsghdr *header = CMSG_FIRSTHDR(&message);
        header->cmsg_level = SOL_SOCKET;
        header->cmsg_type = SCM_RIGHTS;
        header->cmsg_len = CMSG_LEN(sizeof(fence));
        memcpy(CMSG_DATA(header), &fence, sizeof(fence));
    }
    return sendmsg(socket, &message, MSG_NOSIGNAL) == sizeof(payload);
}

static bool receive_message(int socket, bool frame, struct gpu_buffer_key *key, int *fence,
                            uint8_t *kind) {
    uint8_t payload[12] = {0};
    struct iovec data = {.iov_base = payload, .iov_len = sizeof(payload)};
    union { struct cmsghdr alignment; char bytes[CMSG_SPACE(sizeof(int))]; } control = {0};
    struct msghdr message = {.msg_iov = &data, .msg_iovlen = 1,
                             .msg_control = control.bytes, .msg_controllen = sizeof(control.bytes)};
    const ssize_t count = recvmsg(socket, &message, MSG_WAITALL | MSG_CMSG_CLOEXEC);
    if (count <= 0) return false;

    int received = -1;
    const struct cmsghdr *header = CMSG_FIRSTHDR(&message);
    if (header && header->cmsg_level == SOL_SOCKET && header->cmsg_type == SCM_RIGHTS &&
            header->cmsg_len == CMSG_LEN(sizeof(received))) {
        memcpy(&received, CMSG_DATA(header), sizeof(received));
    }
    uint64_t generation = 0;
    if (count == sizeof(payload)) memcpy(&generation, payload + 4, sizeof(generation));
    const bool valid_kind = frame ? payload[0] == 'F' || payload[0] == 'B' :
                                    payload[0] == 'K' || payload[0] == 'R' || payload[0] == 'H';
    if (count == sizeof(payload) && !(message.msg_flags & MSG_CTRUNC) &&
            valid_kind && payload[1] <= GPU_BUFFER_POOL_SIZE &&
            (payload[1] == 0 ? generation == 0 : generation != 0) &&
            payload[2] == (received >= 0) &&
            (frame ? (payload[0] == 'B' || payload[1] != 0) :
                     payload[1] != 0 || received < 0)) {
        *key = (struct gpu_buffer_key){.slot = payload[1], .upright = payload[3] != 0, .generation = generation};
        *fence = received;
        *kind = payload[0];
        return true;
    }
    if (received >= 0) close(received);
    return false;
}

int open_gpu_frame_socket(const char *path) {
    struct sockaddr_un address;
    int listener = create_socket(path, &address);
    if (listener >= 0 && (bind(listener, (struct sockaddr *)&address, sizeof(address)) != 0 ||
            listen(listener, 1) != 0)) {
        close(listener);
        return -1;
    }
    return listener;
}

bool send_gpu_frame(int socket, const struct AHardwareBuffer *buffer, int fence, struct gpu_buffer_key key) {
    // The frame header and fence precede the optional hardware buffer handle.
    return send_message(socket, buffer ? 'B' : 'F', key, fence) &&
            (!buffer || AHardwareBuffer_sendHandleToUnixSocket(buffer, socket) == 0);
}

bool receive_gpu_frame(int socket, struct gpu_frame_cache *cache, struct AHardwareBuffer **buffer,
                       int *fence, struct gpu_buffer_key *key) {
    uint8_t kind;
    if (!receive_message(socket, true, key, fence, &kind)) return false;
    AHardwareBuffer *received = NULL;
    if (kind == 'B') {
        if (AHardwareBuffer_recvHandleFromUnixSocket(socket, &received) != 0) {
            if (*fence >= 0) close(*fence);
            return false;
        }
        if (!key->slot) {
            *buffer = received;
            return true;
        }
        const unsigned int index = key->slot - 1;
        if (cache->buffers[index]) AHardwareBuffer_release(cache->buffers[index]);
        cache->buffers[index] = received;
        cache->generations[index] = key->generation;
    }
    const unsigned int index = key->slot - 1;
    if (!cache->buffers[index] || cache->generations[index] != key->generation) {
        if (*fence >= 0) close(*fence);
        return false;
    }
    *buffer = cache->buffers[index];
    AHardwareBuffer_acquire(*buffer);
    return true;
}

void clear_gpu_frame_cache(struct gpu_frame_cache *cache) {
    for (unsigned int i = 0; i < GPU_BUFFER_POOL_SIZE; ++i) {
        if (cache->buffers[i]) AHardwareBuffer_release(cache->buffers[i]);
    }
    *cache = (struct gpu_frame_cache){0};
}

bool send_gpu_reply(int socket, struct gpu_buffer_key released, int release_fence, enum gpu_surface_state surface) {
    const uint8_t kind = surface == GPU_SURFACE_ATTACHED ? 'R' :
                         surface == GPU_SURFACE_HIDDEN ? 'H' : 'K';
    return send_message(socket, kind, released, release_fence);
}

bool receive_gpu_reply(int socket, struct gpu_buffer_key *released, int *release_fence, enum gpu_surface_state *surface) {
    uint8_t kind;
    if (!receive_message(socket, false, released, release_fence, &kind)) return false;
    if (surface) {
        *surface = kind == 'R' ? GPU_SURFACE_ATTACHED : kind == 'H' ? GPU_SURFACE_HIDDEN : GPU_SURFACE_VISIBLE;
    }
    return true;
}
