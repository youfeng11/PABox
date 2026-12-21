#include "gpu-buffer-wire.h"

#include <android/hardware_buffer.h>
#include <android/native_window_jni.h>
#include <android/surface_control.h>
#include <chrono>
#include <condition_variable>
#include <deque>
#include <jni.h>
#include <memory>
#include <mutex>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>

struct ReleasedBuffer {
    gpu_buffer_key key{};
    int fence = -1;
};

class BufferReleases {
public:
    ~BufferReleases() {
        for (const auto &buffer : ready_) {
            if (buffer.fence >= 0) close(buffer.fence);
        }
    }

    void add(ReleasedBuffer buffer) {
        std::lock_guard<std::mutex> lock(mutex_);
        ready_.push_back(buffer);
        changed_.notify_one();
    }

    ReleasedBuffer take(bool wait) {
        std::unique_lock<std::mutex> lock(mutex_);
        if (wait) changed_.wait_for(lock, std::chrono::seconds(2), [this] { return !ready_.empty(); });
        if (ready_.empty()) return {};
        const auto buffer = ready_.front();
        ready_.pop_front();
        return buffer;
    }

private:
    std::condition_variable changed_;
    std::mutex mutex_;
    std::deque<ReleasedBuffer> ready_;
};

struct FrameClient {
    explicit FrameClient(int socket) : socket(socket) {}
    ~FrameClient() {
        clear_gpu_frame_cache(&buffers);
        close(socket);
    }

    const int socket;
    gpu_frame_cache buffers{};
    unsigned held_images = 0;
    const std::shared_ptr<BufferReleases> releases = std::make_shared<BufferReleases>();
};

struct FrameLayer {
    explicit FrameLayer(ASurfaceControl *control) : control(control) {}

    ASurfaceControl *const control;
    int requested_fps = 0;
    std::shared_ptr<BufferReleases> previous_releases;
    gpu_buffer_key previous_buffer{};
    bool upright = false;
    uint32_t source_width = 0;
    uint32_t source_height = 0;
    int32_t width = 0;
    int32_t height = 0;
};

struct ReleaseCallback {
    std::shared_ptr<BufferReleases> releases;
    ASurfaceControl *control;
    gpu_buffer_key key;
};

static void buffer_released(void *context, ASurfaceTransactionStats *stats) {
    const std::unique_ptr<ReleaseCallback> previous(static_cast<ReleaseCallback *>(context));
    ASurfaceControl **controls = nullptr;
    size_t count = 0;
    ASurfaceTransactionStats_getASurfaceControls(stats, &controls, &count);
    for (size_t i = 0; i < count; ++i) {
        if (controls[i] == previous->control) {
            const int fence = ASurfaceTransactionStats_getPreviousReleaseFenceFd(stats, controls[i]);
            previous->releases->add({previous->key, fence});
            break;
        }
    }
    if (controls) ASurfaceTransactionStats_releaseASurfaceControls(controls);
}

static void release_previous_buffer(FrameLayer &layer, ASurfaceTransaction *transaction) {
    if (!layer.previous_buffer.slot) return;
    // The callback owns the queue even if Android destroys this layer or closes the connection.
    auto *previous = new ReleaseCallback{
        std::move(layer.previous_releases), layer.control, layer.previous_buffer};
    ASurfaceTransaction_setOnComplete(transaction, previous, buffer_released);
    layer.previous_buffer = {};
}

static int ready(int fd) {
    pollfd pending{.fd = fd, .events = POLLIN, .revents = 0};
    int result = poll(&pending, 1, 250);
    if (result <= 0) return result;
    return pending.revents & POLLIN ? 1 : -1;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_youfeng_pabox_SteamGpuOutput_listen(JNIEnv *env, jclass, jstring path) {
    const char *name = env->GetStringUTFChars(path, nullptr);
    if (!name) return -1;
    int result = open_gpu_frame_socket(name);
    env->ReleaseStringUTFChars(path, name);
    return result;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_youfeng_pabox_SteamGpuOutput_accept(JNIEnv *, jclass, jint listener) {
    int result = ready(listener);
    if (result <= 0) return result;
    int socket = accept4(listener, nullptr, nullptr, SOCK_CLOEXEC);
    if (socket >= 0) {
        const timeval timeout{.tv_sec = 1, .tv_usec = 0};
        setsockopt(socket, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout));
        setsockopt(socket, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout));
    }
    return socket < 0 ? socket : reinterpret_cast<jlong>(new FrameClient(socket));
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_youfeng_pabox_SteamGpuOutput_createLayer(JNIEnv *env, jclass, jobject surface) {
    ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
    if (!window) return 0;
    ASurfaceControl *layer = ASurfaceControl_createFromWindow(window, "Prison Architect GPU frames");
    ANativeWindow_release(window);
    return layer ? reinterpret_cast<jlong>(new FrameLayer(layer)) : 0;
}

extern "C" JNIEXPORT void JNICALL
Java_com_youfeng_pabox_SteamGpuOutput_releaseLayer(JNIEnv *, jclass, jlong handle) {
    const std::unique_ptr<FrameLayer> layer(reinterpret_cast<FrameLayer *>(handle));
    if (!layer) return;
    ASurfaceTransaction *transaction = ASurfaceTransaction_create();
    release_previous_buffer(*layer, transaction);
    ASurfaceTransaction_reparent(transaction, layer->control, nullptr);
    ASurfaceTransaction_apply(transaction);
    ASurfaceTransaction_delete(transaction);
    ASurfaceControl_release(layer->control);
}

extern "C" JNIEXPORT void JNICALL
Java_com_youfeng_pabox_SteamGpuOutput_closeClient(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<FrameClient *>(handle);
}

extern "C" JNIEXPORT void JNICALL
Java_com_youfeng_pabox_SteamGpuOutput_closeSocket(JNIEnv *, jclass, jint fd) {
    close(fd);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_youfeng_pabox_SteamGpuOutput_receive(JNIEnv *, jclass, jlong client_handle, jlong layer_handle,
                                            jint width, jint height, jint fps) {
    auto &client = *reinterpret_cast<FrameClient *>(client_handle);
    int available = ready(client.socket);
    if (available <= 0) return available;
    AHardwareBuffer *buffer;
    int fence;
    gpu_buffer_key key;
    if (!receive_gpu_frame(client.socket, &client.buffers, &buffer, &fence, &key)) return -1;

    auto *layer = reinterpret_cast<FrameLayer *>(layer_handle);
    const auto surface = !layer ? GPU_SURFACE_HIDDEN :
                         layer->source_width == 0 ? GPU_SURFACE_ATTACHED : GPU_SURFACE_VISIBLE;
    if (layer) {
        AHardwareBuffer_Desc description;
        AHardwareBuffer_describe(buffer, &description);
        ASurfaceTransaction *transaction = ASurfaceTransaction_create();
        // Only the game layer votes for a refresh rate. Android chooses a supported mode.
        if (layer->requested_fps != fps) {
            ASurfaceTransaction_setFrameRate(transaction, layer->control, static_cast<float>(fps),
                                             ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_DEFAULT);
            layer->requested_fps = fps;
        }
        if (layer->upright != key.upright || layer->source_width != description.width || layer->source_height != description.height ||
                layer->width != width || layer->height != height) {
            const ARect source{.left = 0, .top = 0, .right = static_cast<int32_t>(description.width),
                               .bottom = static_cast<int32_t>(description.height)};
            const ARect destination{.left = 0, .top = 0, .right = width, .bottom = height};
            ASurfaceTransaction_setVisibility(transaction, layer->control, ASURFACE_TRANSACTION_VISIBILITY_SHOW);
            ASurfaceTransaction_setGeometry(transaction, layer->control, source, destination,
                                            key.upright ? 0 : ANATIVEWINDOW_TRANSFORM_MIRROR_VERTICAL);
            layer->upright = key.upright;
            ASurfaceTransaction_setBufferTransparency(transaction, layer->control, ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE);
            layer->source_width = description.width;
            layer->source_height = description.height;
            layer->width = width;
            layer->height = height;
        }
        release_previous_buffer(*layer, transaction);
        ASurfaceTransaction_setBuffer(transaction, layer->control, buffer, fence);
        ASurfaceTransaction_apply(transaction);
        ASurfaceTransaction_delete(transaction);
        if (key.slot) {
            layer->previous_buffer = key;
            layer->previous_releases = client.releases;
        }
    } else if (key.slot) {
        // No consumer read this frame. Its acquire fence still protects the producer's blit.
        client.releases->add({key, fence});
    } else if (fence >= 0) {
        close(fence);
    }
    AHardwareBuffer_release(buffer);
    // Vulkan presents ImageReader-owned buffers. Backpressure on the last
    // slot prevents a blocked dequeue before the worker sees a release fence.
    if (key.upright) ++client.held_images;
    const auto released = client.releases->take(client.held_images >= GPU_BUFFER_POOL_SIZE);
    if (released.key.upright && client.held_images > 0) --client.held_images;
    const bool replied = send_gpu_reply(client.socket, released.key, released.fence, surface);
    if (released.fence >= 0) close(released.fence);
    if (!replied) return -1;
    return layer ? 1 : 0;
}
