// MobileGL split GLX creates remote EGL pbuffers for X drawables. Provide
// ANGLE with an unmapped drawable for its initialization and offscreen work.
#include <X11/Xlib.h>
#include <GL/glxtokens.h>
#include <dlfcn.h>
#include <string.h>
#include <stdlib.h>

extern XID glXCreateWindow(Display *, void *, Window, const int *);
extern void glXDestroyWindow(Display *, XID);
static void *lookup(const char *name) {
    void *lib = dlopen("libMobileGL.so", RTLD_NOW | RTLD_NOLOAD);
    if (!lib) return NULL;
    void *fn = dlsym(lib, name);
    dlclose(lib);
    return fn;
}

XID glXCreatePbuffer(Display *d, void *config, const int *attrs) {
    int width = 0, height = 0;
    if (!d || !config) return None;
    for (const int *p = attrs; p && *p; p += 2) {
        if (*p == GLX_PBUFFER_WIDTH) width = p[1];
        if (*p == GLX_PBUFFER_HEIGHT) height = p[1];
    }
    if (width <= 0 || height <= 0 || width > 16384 || height > 16384) return None;
    Window window = XCreateSimpleWindow(d, DefaultRootWindow(d), 0, 0, width, height, 0, 0, 0);
    if (!window) return None;
    // The pinned MobileGL GLX implementation uses the XID itself as its cache key.
    if (!glXCreateWindow(d, config, window, NULL)) {
        XDestroyWindow(d, window);
        return None;
    }
    return window;
}

void glXDestroyPbuffer(Display *d, XID buffer) {
    if (d && buffer) {
        glXDestroyWindow(d, buffer);
        XDestroyWindow(d, buffer);
    }
}

int glXGetFBConfigAttrib(Display *d, void *cfg, int attr, int *value) {
    typeof(&glXGetFBConfigAttrib) real = lookup("glXGetFBConfigAttrib");
    if (!real) return 1;
    int rc = real(d, cfg, attr, value);
    if (!rc && attr == GLX_DRAWABLE_TYPE && value) *value |= GLX_PBUFFER_BIT;
    return rc;
}

void **glXChooseFBConfig(Display *d, int screen, const int *attrs, int *count) {
    typeof(&glXChooseFBConfig) real = lookup("glXChooseFBConfig");
    if (!real) return NULL;
    size_t n = 0;
    while (attrs && attrs[n]) n += 2;
    if (!n) return real(d, screen, attrs, count);
    int *copy = malloc((n + 1) * sizeof(int));
    if (!copy) return NULL;
    memcpy(copy, attrs, (n + 1) * sizeof(int));
    for (size_t i = 0; i < n; i += 2) {
        // ANGLE requests window, pixmap and pbuffer together during startup.
        // Do not advertise pixmaps or relax a pixmap-only request.
        if (copy[i] == GLX_DRAWABLE_TYPE && (copy[i+1] & GLX_PBUFFER_BIT))
            copy[i+1] = (copy[i+1] & ~(GLX_PBUFFER_BIT | GLX_PIXMAP_BIT)) | GLX_WINDOW_BIT;
    }
    void **matches = real(d, screen, copy, count);
    free(copy);
    return matches;
}

void *glXGetProcAddress(const unsigned char *name) {
#define PROC(fn) if (!strcmp((const char *)name, #fn)) return (void *)fn
    PROC(glXGetProcAddress);
    PROC(glXCreatePbuffer);
    PROC(glXDestroyPbuffer);
    PROC(glXGetFBConfigAttrib);
    PROC(glXChooseFBConfig);
    typeof(&glXGetProcAddress) real = lookup("glXGetProcAddress");
    return real ? real(name) : NULL;
}

void *glXGetProcAddressARB(const unsigned char *name) {
    return glXGetProcAddress(name);
}
