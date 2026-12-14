// MobileGL supports X11 via GLX. Adapt EGL X11 drawables to remote pbuffers
// for clients which load libEGL directly. PABox Xvfb uses 24-bit TrueColor.
#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>

typedef struct WindowSurface {
    EGLSurface surface;
    EGLDisplay display;
    Display *x;
    Window window;
    XImage *image;
    GC gc;
    struct WindowSurface *next;
} WindowSurface;

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static WindowSurface *windows;

// libGLESv2 can have already loaded MobileGL before this shim.
static void *mobilegl(const char *name) {
    void *handle = dlopen("libMobileGL.so", RTLD_NOW | RTLD_NOLOAD);
    if (!handle) return NULL;
    void *result = dlsym(handle, name);
    dlclose(handle);
    return result;
}

static void release(WindowSurface *w) {
    if (w->image) XDestroyImage(w->image);
    if (w->gc) XFreeGC(w->x, w->gc);
    if (w->x) XCloseDisplay(w->x);
    free(w);
}

EGLSurface eglCreateWindowSurface(EGLDisplay d, EGLConfig cfg, EGLNativeWindowType win, const EGLint *attrs) {
    (void)attrs;
    WindowSurface *w = calloc(1, sizeof(*w));
    if (!w) return EGL_NO_SURFACE;
    w->window = (Window)win;
    w->display = d;
    w->x = XOpenDisplay(NULL);
    XWindowAttributes a;
    if (!w->x || !XGetWindowAttributes(w->x, w->window, &a) || (a.depth != 24 && a.depth != 32)) goto fail;
    w->image = XCreateImage(w->x, a.visual, a.depth, ZPixmap, 0, NULL, a.width, a.height, 32, 0);
    if (!w->image || w->image->bytes_per_line != a.width * 4) goto fail;
    w->image->data = calloc(a.height, w->image->bytes_per_line);
    w->gc = XCreateGC(w->x, w->window, 0, NULL);
    if (!w->gc || !w->image->data) goto fail;
    EGLint size[] = { EGL_WIDTH, a.width, EGL_HEIGHT, a.height, EGL_NONE };
    w->surface = eglCreatePbufferSurface(d, cfg, size);
    if (!w->surface) goto fail;
    pthread_mutex_lock(&lock);
    w->next = windows;
    windows = w;
    pthread_mutex_unlock(&lock);
    return w->surface;
fail:
    release(w);
    return EGL_NO_SURFACE;
}

static void forget(EGLDisplay d, EGLSurface s) {
    pthread_mutex_lock(&lock);
    for (WindowSurface **p = &windows; *p;) {
        WindowSurface *w = *p;
        if (w->display == d && (!s || w->surface == s)) {
            *p = w->next;
            release(w);
        } else p = &w->next;
    }
    pthread_mutex_unlock(&lock);
}

EGLBoolean eglDestroySurface(EGLDisplay d, EGLSurface s) {
    typeof(&eglDestroySurface) destroy = mobilegl("eglDestroySurface");
    if (!destroy || !destroy(d, s)) return EGL_FALSE;
    if (s) forget(d, s);
    return EGL_TRUE;
}

EGLBoolean eglTerminate(EGLDisplay d) {
    typeof(&eglTerminate) terminate = mobilegl("eglTerminate");
    if (!terminate || !terminate(d)) return EGL_FALSE;
    forget(d, EGL_NO_SURFACE);
    return EGL_TRUE;
}

#include "x11-readback.h"

EGLBoolean eglSwapBuffers(EGLDisplay d, EGLSurface s) {
    typeof(&eglSwapBuffers) swap = mobilegl("eglSwapBuffers");
    pthread_mutex_lock(&lock);
    for (WindowSurface *w = windows; w; w = w->next) {
        if (w->display == d && w->surface == s && eglGetCurrentSurface(EGL_READ) == s) {
            present_x11(w->x, w->window, w->gc, w->image);
            break;
        }
    }
    pthread_mutex_unlock(&lock);
    return swap && swap(d, s);
}

EGLSurface eglCreatePlatformWindowSurface(EGLDisplay d, EGLConfig cfg, void *window, const EGLAttrib *attrs) {
    (void)attrs;
    return window ? eglCreateWindowSurface(d, cfg, (EGLNativeWindowType)*(Window *)window, NULL) : EGL_NO_SURFACE;
}

EGLSurface eglCreatePlatformWindowSurfaceEXT(EGLDisplay d, EGLConfig cfg, void *window, const EGLint *attrs) {
    (void)attrs;
    return eglCreatePlatformWindowSurface(d, cfg, window, NULL);
}

EGLBoolean eglSwapBuffersWithDamageKHR(EGLDisplay d, EGLSurface s, const EGLint *rects, EGLint count) {
    (void)rects;
    (void)count;
    return eglSwapBuffers(d, s);
}

EGLBoolean eglSwapBuffersWithDamageEXT(EGLDisplay d, EGLSurface s, const EGLint *rects, EGLint count) {
    (void)rects;
    (void)count;
    return eglSwapBuffers(d, s);
}

__eglMustCastToProperFunctionPointerType eglGetProcAddress(const char *name) {
    typeof(&eglGetProcAddress) get = mobilegl("eglGetProcAddress");
#define EXPORT(fn) if (!strcmp(name, #fn)) return (__eglMustCastToProperFunctionPointerType)fn
    EXPORT(eglCreateWindowSurface);
    EXPORT(eglCreatePlatformWindowSurface);
    EXPORT(eglCreatePlatformWindowSurfaceEXT);
    EXPORT(eglSwapBuffersWithDamageKHR);
    EXPORT(eglSwapBuffersWithDamageEXT);
    EXPORT(eglDestroySurface);
    EXPORT(eglTerminate);
    EXPORT(eglSwapBuffers);
    return get ? get(name) : NULL;
}
