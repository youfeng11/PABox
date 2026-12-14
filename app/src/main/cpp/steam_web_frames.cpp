#include "gpu-buffer-wire.h"

#include <android/hardware_buffer.h>
#include <android/log.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <atomic>
#include <jni.h>
#include <map>
#include <deque>
#include <memory>
#include <mutex>
#include <poll.h>
#include <sys/socket.h>
#include <sys/eventfd.h>
#include <thread>
#include <unistd.h>

namespace {
constexpr size_t maxWindows = 48;
// Reserve space for the main browser and content surfaces even when Steam
// creates every popup before showing the first page.
constexpr uint64_t popupBudget = 16ull << 20;
constexpr uint64_t windowBudget = 96ull << 20;
struct Frame {
    AHardwareBuffer *buffer = nullptr;
    gpu_buffer_key key{};
    int fence = -1;
    bool sampled = false;
    uint64_t bytes = 0;
    bool popup = false;
    ~Frame() {
        if (buffer) AHardwareBuffer_release(buffer);
        if (fence >= 0) close(fence);
    }
};

struct Receiver {
    std::atomic<bool> stopped{false};
    std::atomic<int> serial{0};
    const int signal = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    ~Receiver() { if (signal >= 0) close(signal); }

    void changed() {
        ++serial;
        eventfd_write(signal, 1);
    }

    std::mutex lock;
    std::map<uint32_t, Frame> windows;
    // Recycle a pooled slot from a destroyed drawable with the next free reply.
    std::deque<std::unique_ptr<Frame>> retired;

    void retire(uint32_t xid) {
        auto it = windows.find(xid);
        if (it == windows.end()) return;
        if (it->second.key.slot) {
            auto pending = std::make_unique<Frame>();
            std::swap(pending->fence, it->second.fence);
            pending->key = it->second.key;
            retired.push_back(std::move(pending));
        }
        windows.erase(it);
        changed();
    }

    bool readable(int fd) {
        pollfd p{fd, POLLIN, 0};
        while (!stopped) {
            int n = poll(&p, 1, 150);
            if (n > 0) return p.revents & POLLIN;
            if (n < 0 && errno != EINTR) break;
        }
        return false;
    }

    void receive(int fd) {
        gpu_frame_cache cache{};
        while (readable(fd)) {
            uint32_t xid;
            Frame incoming;
            if (recv(fd, &xid, sizeof(xid), MSG_WAITALL) != sizeof(xid) || !xid ||
                !receive_gpu_frame(fd, &cache, &incoming.buffer, &incoming.fence, &incoming.key)) break;
            AHardwareBuffer_Desc desc{};
            AHardwareBuffer_describe(incoming.buffer, &desc);
            const uint64_t size = uint64_t(desc.stride) * desc.height * 4;
            bool accepted = false;
            {
                std::lock_guard<std::mutex> guard(lock);
                uint64_t used = 0;
                const uint64_t budget = desc.width < 640 ? popupBudget : windowBudget;
                for (const auto &entry : windows) {
                    if (entry.first != xid && entry.second.popup == (desc.width < 640)) used += entry.second.bytes;
                }
                if (used + size <= budget && (windows.count(xid) || windows.size() < maxWindows)) {
                    auto &slot = windows[xid];
                    std::swap(slot.buffer, incoming.buffer);
                    std::swap(slot.key, incoming.key);
                    std::swap(slot.fence, incoming.fence);
                    slot.bytes = size;
                    slot.popup = desc.width < 640;
                    slot.sampled = false;
                    changed();
                    accepted = true;
                } else {
                    retire(xid);
                }
                if (!incoming.key.slot && !retired.empty()) {
                    std::swap(incoming.fence, retired.front()->fence);
                    std::swap(incoming.key, retired.front()->key);
                    retired.pop_front();
                }
            }
            // The previous buffer can be recycled after the last draw (or its
            // original acquire fence when it was superseded before drawing).
            if (!send_gpu_reply(fd, incoming.key, incoming.key.slot ? incoming.fence : -1,
                                accepted ? GPU_SURFACE_VISIBLE : GPU_SURFACE_HIDDEN)) break;
        }
        clear_gpu_frame_cache(&cache);
        std::lock_guard<std::mutex> guard(lock);
        windows.clear();
        retired.clear();
        changed();
    }

    void run(int server) {
        while (readable(server)) {
            int fd = accept4(server, nullptr, nullptr, SOCK_CLOEXEC);
            if (fd < 0) continue;
            timeval deadline{1, 0};
            setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &deadline, sizeof(deadline));
            setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &deadline, sizeof(deadline));
            receive(fd);
            close(fd);
        }
        close(server);
    }
};

using Handle = std::shared_ptr<Receiver>;
Receiver &receiver(jlong h) { return **reinterpret_cast<Handle *>(h); }

#define PROC(type, name) static const auto name = reinterpret_cast<type>(eglGetProcAddress(#name))
PROC(PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC, eglGetNativeClientBufferANDROID);
PROC(PFNEGLCREATEIMAGEKHRPROC, eglCreateImageKHR);
PROC(PFNEGLDESTROYIMAGEKHRPROC, eglDestroyImageKHR);
PROC(PFNGLEGLIMAGETARGETTEXTURE2DOESPROC, glEGLImageTargetTexture2DOES);
PROC(PFNEGLCREATESYNCKHRPROC, eglCreateSyncKHR);
PROC(PFNEGLDESTROYSYNCKHRPROC, eglDestroySyncKHR);
PROC(PFNEGLWAITSYNCKHRPROC, eglWaitSyncKHR);
PROC(PFNEGLDUPNATIVEFENCEFDANDROIDPROC, eglDupNativeFenceFDANDROID);

bool draw(Frame &frame, const jint *rects, int count) {
    EGLDisplay display = eglGetCurrentDisplay();
    if (display == EGL_NO_DISPLAY) return false;
    if (!frame.sampled && frame.fence >= 0) {
        const EGLint attrs[] = {EGL_SYNC_NATIVE_FENCE_FD_ANDROID, dup(frame.fence), EGL_NONE};
        if (attrs[1] < 0) return false;
        EGLSyncKHR acquire = eglCreateSyncKHR(display, EGL_SYNC_NATIVE_FENCE_ANDROID, attrs);
        if (!acquire) return false;
        bool waited = eglWaitSyncKHR(display, acquire, 0);
        eglDestroySyncKHR(display, acquire);
        if (!waited) return false;
    }
    auto native = eglGetNativeClientBufferANDROID(frame.buffer);
    EGLImageKHR image = eglCreateImageKHR(display, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, native, nullptr);
    if (!image) return false;
    glEGLImageTargetTexture2DOES(GL_TEXTURE_2D, image);
    eglDestroyImageKHR(display, image);
    if (glGetError() != GL_NO_ERROR) return false;
    glViewport(rects[0], rects[1], rects[2], rects[3]);
    glEnable(GL_SCISSOR_TEST);
    for (int i = 4; i < count; i += 4) {
        glScissor(rects[i], rects[i+1], rects[i+2], rects[i+3]);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }
    glDisable(GL_SCISSOR_TEST);
    if (frame.fence >= 0) close(frame.fence);
    frame.fence = -1;
    frame.sampled = true;
    if (frame.key.slot) {
        EGLSyncKHR release = eglCreateSyncKHR(display, EGL_SYNC_NATIVE_FENCE_ANDROID, nullptr);
        if (release) {
            glFlush();
            frame.fence = eglDupNativeFenceFDANDROID(display, release);
            eglDestroySyncKHR(display, release);
        }
        if (frame.fence < 0) glFinish();
    }
    return true;
}
}

#define WEB(name) Java_com_youfeng_pabox_steam_WebFrames_##name
extern "C" JNIEXPORT jlong JNICALL WEB(startNative)(JNIEnv *env, jobject, jstring path) {
    if (!eglGetNativeClientBufferANDROID || !eglCreateImageKHR || !eglDestroyImageKHR ||
        !glEGLImageTargetTexture2DOES || !eglCreateSyncKHR || !eglDestroySyncKHR ||
        !eglWaitSyncKHR || !eglDupNativeFenceFDANDROID) return 0;
    const char *name = env->GetStringUTFChars(path, nullptr);
    if (!name) return 0;
    int fd = open_gpu_frame_socket(name);
    env->ReleaseStringUTFChars(path, name);
    if (fd < 0) return 0;
    auto handle = new Handle(std::make_shared<Receiver>());
    if ((*handle)->signal < 0) {
        close(fd);
        delete handle;
        return 0;
    }
    std::thread(&Receiver::run, *handle, fd).detach();
    return reinterpret_cast<jlong>(handle);
}

extern "C" JNIEXPORT void JNICALL WEB(stopNative)(JNIEnv *, jobject, jlong h) {
    receiver(h).stopped = true;
    delete reinterpret_cast<Handle *>(h);
}

extern "C" JNIEXPORT jint JNICALL WEB(wakeNative)(JNIEnv *, jobject, jlong h) {
    return dup(receiver(h).signal);
}

extern "C" JNIEXPORT jint JNICALL WEB(serialNative)(JNIEnv *, jobject, jlong h) {
    return receiver(h).serial;
}

extern "C" JNIEXPORT jintArray JNICALL WEB(windowsNative)(JNIEnv *env, jobject, jlong h) {
    auto &r = receiver(h);
    std::lock_guard<std::mutex> guard(r.lock);
    jint ids[maxWindows];
    int n = 0;
    for (auto &entry : r.windows) ids[n++] = entry.first;
    jintArray out = env->NewIntArray(n);
    if (out) env->SetIntArrayRegion(out, 0, n, ids);
    return out;
}

extern "C" JNIEXPORT void JNICALL WEB(forgetNative)(JNIEnv *, jobject, jlong h, jint xid) {
    auto &r = receiver(h);
    std::lock_guard<std::mutex> guard(r.lock);
    r.retire(xid);
}

extern "C" JNIEXPORT void JNICALL WEB(drawNative)(JNIEnv *env, jobject, jlong h, jint xid, jintArray rects) {
    auto &r = receiver(h);
    std::lock_guard<std::mutex> guard(r.lock);
    auto it = r.windows.find(xid);
    if (it == r.windows.end()) return;
    int n = env->GetArrayLength(rects);
    if (n < 8 || n % 4) return;
    jint *values = env->GetIntArrayElements(rects, nullptr);
    if (!values) return;
    if (!draw(it->second, values, n)) {
        __android_log_print(ANDROID_LOG_WARN, "PABox/Web", "Buffer import failed, returning to X11");
        r.stopped = true;
    }
    env->ReleaseIntArrayElements(rects, values, JNI_ABORT);
}
