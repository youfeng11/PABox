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

static bool send_message(int socket, uint8_t kind, uint8_t slot, int fence) {
    uint8_t payload[] = {kind, slot, fence >= 0};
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

static bool receive_message(int socket, uint8_t kind, uint8_t *slot, int *fence,
                            enum gpu_surface_state *surface) {
    uint8_t payload[3];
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
    if (count == sizeof(payload) && !(message.msg_flags & MSG_CTRUNC) &&
            (payload[0] == kind || (kind == 'K' && (payload[0] == 'R' || payload[0] == 'H'))) &&
            payload[1] <= GPU_BUFFER_POOL_SIZE &&
            payload[2] == (received >= 0) &&
            (kind == 'F' ? received >= 0 : payload[1] != 0 || received < 0)) {
        *slot = payload[1];
        *fence = received;
        if (surface) {
            *surface = payload[0] == 'R' ? GPU_SURFACE_ATTACHED :
                       payload[0] == 'H' ? GPU_SURFACE_HIDDEN : GPU_SURFACE_VISIBLE;
        }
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

bool send_gpu_frame(int socket, const struct AHardwareBuffer *buffer, int fence, uint8_t slot) {
    return AHardwareBuffer_sendHandleToUnixSocket(buffer, socket) == 0 &&
            send_message(socket, 'F', slot, fence);
}

bool receive_gpu_frame(int socket, struct AHardwareBuffer **buffer, int *fence, uint8_t *slot) {
    if (AHardwareBuffer_recvHandleFromUnixSocket(socket, buffer) != 0) return false;
    if (receive_message(socket, 'F', slot, fence, NULL)) return true;
    AHardwareBuffer_release(*buffer);
    return false;
}

bool send_gpu_reply(int socket, uint8_t released_slot, int release_fence, enum gpu_surface_state surface) {
    const uint8_t kind = surface == GPU_SURFACE_ATTACHED ? 'R' :
                         surface == GPU_SURFACE_HIDDEN ? 'H' : 'K';
    return send_message(socket, kind, released_slot, release_fence);
}

bool receive_gpu_reply(int socket, uint8_t *released_slot, int *release_fence, enum gpu_surface_state *surface) {
    return receive_message(socket, 'K', released_slot, release_fence, surface);
}
